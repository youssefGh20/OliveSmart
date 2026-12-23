"""
Single-worker Pika RabbitMQ consumer for ml.analysis.requested.
Runs job processing in a worker thread while keeping the AMQP connection alive
with connection.process_data_events() so CPU inference never drops RabbitMQ heartbeats.
"""

import logging
import threading
import time
from typing import Optional

import pika
from pika.exceptions import AMQPError

from app.config import Settings
from app.workers.processor import AnalysisJobProcessor

logger = logging.getLogger(__name__)


class RabbitAnalysisConsumer:
    def __init__(self, settings: Settings, processor: AnalysisJobProcessor) -> None:
        self.settings = settings
        self.processor = processor
        self._stop_event = threading.Event()
        self._connected = threading.Event()
        self._thread: Optional[threading.Thread] = None

    @property
    def is_connected(self) -> bool:
        return self._connected.is_set()

    def start(self) -> None:
        if self._thread is not None and self._thread.is_alive():
            return
        self._stop_event.clear()
        self._thread = threading.Thread(
            target=self._run_forever, name="rabbitmq-ml-consumer", daemon=True
        )
        self._thread.start()

    def stop(self) -> None:
        self._stop_event.set()
        if self._thread is not None and self._thread.is_alive():
            self._thread.join(timeout=10.0)
        self._connected.clear()

    def _connect(self) -> pika.BlockingConnection:
        creds = pika.PlainCredentials(self.settings.rabbit_user, self.settings.rabbit_password)
        params = pika.ConnectionParameters(
            host=self.settings.rabbit_host,
            port=self.settings.rabbit_port,
            credentials=creds,
            heartbeat=60,
            blocked_connection_timeout=300,
            connection_attempts=3,
            retry_delay=2,
        )
        return pika.BlockingConnection(params)

    def _declare_topology(self, channel: pika.adapters.blocking_connection.BlockingChannel) -> None:
        dlq_name = f"{self.settings.rabbit_queue_requested}.dlq"
        channel.exchange_declare(
            exchange=self.settings.rabbit_exchange,
            exchange_type="topic",
            durable=True,
        )
        channel.exchange_declare(
            exchange=self.settings.rabbit_dlx,
            exchange_type="direct",
            durable=True,
        )
        channel.queue_declare(queue=dlq_name, durable=True)
        channel.queue_bind(queue=dlq_name, exchange=self.settings.rabbit_dlx, routing_key=dlq_name)

        channel.queue_declare(
            queue=self.settings.rabbit_queue_requested,
            durable=True,
            arguments={
                "x-dead-letter-exchange": self.settings.rabbit_dlx,
                "x-dead-letter-routing-key": dlq_name,
            },
        )
        channel.queue_bind(
            queue=self.settings.rabbit_queue_requested,
            exchange=self.settings.rabbit_exchange,
            routing_key=self.settings.rabbit_routing_requested,
        )
        channel.basic_qos(prefetch_count=1)

    def _run_forever(self) -> None:
        backoff = 1.0
        while not self._stop_event.is_set():
            connection: Optional[pika.BlockingConnection] = None
            try:
                connection = self._connect()
                channel = connection.channel()
                self._declare_topology(channel)
                self._connected.set()
                backoff = 1.0
                logger.info(
                    "RabbitMQ consumer connected to %s:%d queue=%s",
                    self.settings.rabbit_host,
                    self.settings.rabbit_port,
                    self.settings.rabbit_queue_requested,
                )

                for method, properties, body in channel.consume(
                    queue=self.settings.rabbit_queue_requested,
                    auto_ack=False,
                    inactivity_timeout=1.0,
                ):
                    if self._stop_event.is_set():
                        break
                    if method is None:
                        continue
                    self._handle_delivery(connection, channel, method, properties, body)

            except AMQPError as exc:
                self._connected.clear()
                logger.warning("RabbitMQ connection error (%s); reconnecting in %.1fs", type(exc).__name__, backoff)
                self._stop_event.wait(backoff)
                backoff = min(30.0, backoff * 2.0)
            except Exception as exc:
                self._connected.clear()
                logger.exception("Unexpected consumer error: %s; retrying in %.1fs", exc, backoff)
                self._stop_event.wait(backoff)
                backoff = min(30.0, backoff * 2.0)
            finally:
                self._connected.clear()
                if connection is not None and connection.is_open:
                    try:
                        connection.close()
                    except Exception:
                        pass

    def _handle_delivery(self, connection, channel, method, properties, body: bytes) -> None:
        """
        Executes processor.process_envelope() in a dedicated worker thread while pumping
        connection.process_data_events() so AMQP heartbeats stay healthy during CPU inference.
        """
        result_exc: list[Optional[BaseException]] = [None]
        done = threading.Event()

        def _run_job() -> None:
            try:
                self.processor.process_envelope(body)
            except BaseException as exc:
                result_exc[0] = exc
            finally:
                done.set()

        job_thread = threading.Thread(target=_run_job, name="ml-job-exec", daemon=True)
        job_thread.start()

        while not done.wait(timeout=1.0):
            connection.process_data_events(time_limit=0.1)

        err = result_exc[0]
        if err is None:
            channel.basic_ack(delivery_tag=method.delivery_tag)
            return

        # Bounded retry on malformed / pre-claim transient errors before dead-lettering
        headers = dict(properties.headers or {}) if properties and properties.headers else {}
        retry_count = int(headers.get("x-ml-retry-count", 0))
        is_permanent_parse_error = isinstance(err, ValueError)

        if not is_permanent_parse_error and retry_count < self.settings.max_message_retries:
            next_retry = retry_count + 1
            logger.warning(
                "Pre-claim error (%s); republishing message for retry %d/%d",
                type(err).__name__,
                next_retry,
                self.settings.max_message_retries,
            )
            headers["x-ml-retry-count"] = next_retry
            new_props = pika.BasicProperties(
                content_type=getattr(properties, "content_type", "application/json"),
                content_encoding=getattr(properties, "content_encoding", "utf-8"),
                delivery_mode=2,
                message_id=getattr(properties, "message_id", None),
                correlation_id=getattr(properties, "correlation_id", None),
                type=getattr(properties, "type", None),
                headers=headers,
            )
            channel.basic_publish(
                exchange=self.settings.rabbit_exchange,
                routing_key=self.settings.rabbit_routing_requested,
                body=body,
                properties=new_props,
            )
            channel.basic_ack(delivery_tag=method.delivery_tag)
        else:
            logger.error(
                "Dead-lettering message deliveryTag=%s after %d retries (%s: %s)",
                method.delivery_tag,
                retry_count,
                type(err).__name__,
                err,
            )
            channel.basic_nack(delivery_tag=method.delivery_tag, requeue=False)
