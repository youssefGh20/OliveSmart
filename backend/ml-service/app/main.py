import logging
from contextlib import asynccontextmanager
from typing import Optional

from fastapi import FastAPI

from app.api.routes import router
from app.clients.analysis_client import AnalysisClient
from app.clients.auth_client import ServiceTokenProvider
from app.clients.observation_client import ObservationClient
from app.config import Settings
from app.inference.engine import V5InferenceEngine
from app.messaging.consumer import RabbitAnalysisConsumer
from app.models.bundle import ArtifactIntegrityError, V5ModelBundle, load_v5_bundle
from app.security.jwt_auth import InternalJwtVerifier, build_verifier
from app.workers.processor import AnalysisJobProcessor, WorkerMetrics

logging.basicConfig(
    level=logging.INFO,
    format="%(asctime)s %(levelname)s [%(name)s] %(message)s",
)
logger = logging.getLogger(__name__)


def create_app(
    settings: Optional[Settings] = None,
    bundle: Optional[V5ModelBundle] = None,
    jwt_verifier: Optional[InternalJwtVerifier] = None,
    start_worker: Optional[bool] = None,
) -> FastAPI:
    cfg = settings or Settings()

    @asynccontextmanager
    async def lifespan(app: FastAPI):
        app.state.settings = cfg
        app.state.worker_metrics = WorkerMetrics()
        app.state.jwt_verifier = jwt_verifier or build_verifier(cfg)
        app.state.consumer = None
        app.state.load_error = None

        loaded_bundle = bundle
        if loaded_bundle is None:
            try:
                loaded_bundle = load_v5_bundle(
                    artifacts_dir=cfg.artifacts_dir,
                    hash_manifest_path=cfg.artifact_hash_manifest,
                    verify_hashes=cfg.verify_artifact_hashes,
                    supported_area_id=cfg.supported_area_id,
                    requested_device=cfg.device,
                    torch_num_threads=cfg.torch_num_threads,
                )
            except ArtifactIntegrityError as exc:
                logger.error("Failed to load V5 model bundle: %s", exc)
                app.state.bundle = None
                app.state.load_error = str(exc)
                yield
                return

        app.state.bundle = loaded_bundle
        engine = V5InferenceEngine(loaded_bundle, chunk_size=cfg.inference_chunk_size)
        app.state.engine = engine

        token_provider = ServiceTokenProvider(
            auth_issuer=cfg.auth_base_url or cfg.auth_issuer,
            client_id=cfg.client_id,
            client_secret=cfg.client_secret,
            connect_timeout=cfg.http_connect_timeout,
            read_timeout=15.0,
            max_retries=cfg.http_max_retries,
        )
        obs_client = ObservationClient(
            base_url=cfg.observation_base_url,
            token_provider=token_provider,
            connect_timeout=cfg.http_connect_timeout,
            read_timeout=cfg.http_read_timeout,
            max_retries=cfg.http_max_retries,
        )
        ana_client = AnalysisClient(
            base_url=cfg.analysis_base_url,
            token_provider=token_provider,
            connect_timeout=cfg.http_connect_timeout,
            read_timeout=cfg.http_read_timeout,
            max_retries=cfg.http_max_retries,
        )
        processor = AnalysisJobProcessor(
            settings=cfg,
            bundle=loaded_bundle,
            engine=engine,
            observation_client=obs_client,
            analysis_client=ana_client,
            metrics=app.state.worker_metrics,
        )
        app.state.processor = processor

        should_run_worker = cfg.worker_enabled if start_worker is None else start_worker
        if should_run_worker:
            consumer = RabbitAnalysisConsumer(cfg, processor)
            consumer.start()
            app.state.consumer = consumer

        try:
            yield
        finally:
            if app.state.consumer is not None:
                app.state.consumer.stop()

    app = FastAPI(
        title="OliveSmart ML Service",
        version="1.0.0",
        docs_url=None,
        redoc_url=None,
        openapi_url=None,
        lifespan=lifespan,
    )
    app.include_router(router)
    return app


app = create_app()
