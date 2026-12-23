from pathlib import Path
from typing import Optional
from pydantic import Field
from pydantic_settings import BaseSettings, SettingsConfigDict


_DEFAULT_SERVICE_DIR = Path(__file__).resolve().parent.parent
_DEFAULT_REPO_ROOT = _DEFAULT_SERVICE_DIR.parent.parent


class Settings(BaseSettings):
    model_config = SettingsConfigDict(
        env_file=str(_DEFAULT_REPO_ROOT / ".env"),
        env_file_encoding="utf-8",
        extra="ignore",
        populate_by_name=True,
    )

    # HTTP server (localhost only during development)
    host: str = Field(default="127.0.0.1", alias="OLIVE_ML_HOST")
    port: int = Field(default=8085, alias="OLIVE_ML_PORT")

    # Model artifacts
    artifacts_dir: Path = Field(
        default=_DEFAULT_SERVICE_DIR / "artifacts" / "v5",
        alias="OLIVE_ML_ARTIFACTS_DIR",
    )
    artifact_hash_manifest: Path = Field(
        default=_DEFAULT_REPO_ROOT / "data" / "ml" / "artifact_sha256.json",
        alias="OLIVE_ML_HASH_MANIFEST",
    )
    verify_artifact_hashes: bool = Field(default=True, alias="OLIVE_ML_VERIFY_HASHES")
    supported_area_id: str = Field(
        default="00000000-0000-4000-8000-000000000001",
        alias="OLIVE_ML_SUPPORTED_AREA_ID",
    )

    # Runtime inference device (CPU default; GPU optional)
    device: str = Field(default="cpu", alias="OLIVE_ML_DEVICE")
    torch_num_threads: int = Field(default=2, alias="OLIVE_ML_TORCH_THREADS")
    inference_chunk_size: int = Field(default=8192, alias="OLIVE_ML_INFERENCE_CHUNK_SIZE")

    # OAuth2 / JWT (Auth Service: canonical public issuer vs private token/JWKS endpoints)
    auth_issuer: str = Field(default="http://127.0.0.1:8083", alias="OLIVE_AUTH_ISSUER")
    auth_base_url: Optional[str] = Field(default=None, alias="OLIVE_AUTH_BASE_URL")
    jwks_uri: str = Field(default="http://127.0.0.1:8083/oauth2/jwks", alias="OLIVE_AUTH_JWKS_URI")
    internal_audience: str = Field(default="olivesmart-internal", alias="OLIVE_ML_INTERNAL_AUDIENCE")
    client_id: str = Field(default="ml-service-client", alias="OLIVE_ML_CLIENT_ID")
    client_secret: str = Field(default="", alias="OLIVE_AUTH_ML_CLIENT_SECRET")

    # Downstream Java internal APIs
    observation_base_url: str = Field(default="http://127.0.0.1:8082", alias="OLIVE_OBSERVATION_BASE_URL")
    analysis_base_url: str = Field(default="http://127.0.0.1:8084", alias="OLIVE_ANALYSIS_BASE_URL")
    http_connect_timeout: float = Field(default=5.0, alias="OLIVE_ML_HTTP_CONNECT_TIMEOUT")
    http_read_timeout: float = Field(default=90.0, alias="OLIVE_ML_HTTP_READ_TIMEOUT")
    http_max_retries: int = Field(default=3, alias="OLIVE_ML_HTTP_MAX_RETRIES")

    # RabbitMQ
    rabbit_host: str = Field(default="127.0.0.1", alias="OLIVE_RABBIT_HOST")
    rabbit_port: int = Field(default=5673, alias="OLIVE_RABBIT_PORT")
    rabbit_user: str = Field(default="olivesmart", alias="OLIVE_RABBIT_USER")
    rabbit_password: str = Field(default="", alias="OLIVE_RABBIT_PASSWORD")
    rabbit_exchange: str = Field(default="olivesmart.events", alias="OLIVE_RABBIT_EXCHANGE")
    rabbit_dlx: str = Field(default="olivesmart.dlx", alias="OLIVE_RABBIT_DLX")
    rabbit_queue_requested: str = Field(default="ml.analysis.requested", alias="OLIVE_ML_QUEUE_REQUESTED")
    rabbit_routing_requested: str = Field(default="analysis.requested.v1", alias="OLIVE_ML_ROUTING_REQUESTED")

    # Worker execution protocol
    worker_enabled: bool = Field(default=True, alias="OLIVE_ML_WORKER_ENABLED")
    worker_id: str = Field(default="ml-worker-v5-1", alias="OLIVE_ML_WORKER_ID")
    lease_seconds: int = Field(default=180, alias="OLIVE_ML_LEASE_SECONDS")
    heartbeat_interval_seconds: int = Field(default=30, alias="OLIVE_ML_HEARTBEAT_INTERVAL_SECONDS")
    obs_page_limit: int = Field(default=5000, alias="OLIVE_ML_OBS_PAGE_LIMIT")
    result_batch_size: int = Field(default=2500, alias="OLIVE_ML_RESULT_BATCH_SIZE")
    max_message_retries: int = Field(default=2, alias="OLIVE_ML_MAX_MESSAGE_RETRIES")
