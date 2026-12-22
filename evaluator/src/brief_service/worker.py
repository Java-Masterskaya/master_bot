import asyncio
import logging
from contextlib import suppress
from dataclasses import dataclass
from importlib.metadata import version

import nats
from nats.js.api import AckPolicy, ConsumerConfig, KeyValueConfig
from nats.js.errors import (
    BucketNotFoundError,
    KeyNotFoundError,
    KeyWrongLastSequenceError,
)
from pydantic import ConfigDict, ValidationError

from brief_service.evaluation_contract import (
    EvaluationError,
    EvaluationRequest,
    EvaluationResult,
    Usage,
)
from brief_service.pipeline import MODEL, evaluate

logger = logging.getLogger(__name__)
STREAM = "EVAL"
REQUESTS = "eval.requests.v1"
RESULTS = "eval.results.v1"
DURABLE = "evaluator"
RESULT_CACHE = "EVAL_WORKER_RESULTS"
MAX_DELIVER = 3


class QueueEvaluationRequest(EvaluationRequest):
    model_config = ConfigDict(extra="ignore")


@dataclass(frozen=True)
class WorkerSettings:
    url: str
    parallelism: int = 1

    def __post_init__(self):
        if self.parallelism < 1:
            raise ValueError("EVALUATOR_PARALLELISM must be positive")


class EvaluationWorker:
    def __init__(self, settings: WorkerSettings, evaluator=evaluate):
        self.settings = settings
        self.evaluator = evaluator
        self.stopping = asyncio.Event()
        self.client = None
        self.ready = False

    def healthy(self) -> bool:
        return self.ready and self.client is not None and self.client.is_connected

    async def run(self) -> None:
        while not self.stopping.is_set():
            try:
                self.client = await nats.connect(
                    self.settings.url, connect_timeout=2, max_reconnect_attempts=-1
                )
                await self.consume(self.client.jetstream())
            except asyncio.CancelledError:
                raise
            except Exception as error:
                logger.warning("Evaluation worker disconnected: %s", type(error).__name__)
                with suppress(TimeoutError):
                    await asyncio.wait_for(self.stopping.wait(), timeout=2)
            finally:
                self.ready = False
                if self.client is not None:
                    await self.client.close()
                    self.client = None

    async def consume(self, jetstream) -> None:
        subscription = await jetstream.pull_subscribe(
            REQUESTS,
            durable=DURABLE,
            stream=STREAM,
            config=ConsumerConfig(
                durable_name=DURABLE,
                filter_subject=REQUESTS,
                ack_policy=AckPolicy.EXPLICIT,
                ack_wait=300,
                max_deliver=MAX_DELIVER,
            ),
        )
        try:
            cache = await jetstream.key_value(RESULT_CACHE)
        except BucketNotFoundError:
            cache = await jetstream.create_key_value(
                KeyValueConfig(bucket=RESULT_CACHE, ttl=7 * 24 * 60 * 60)
            )
        max_deliver = (await subscription.consumer_info()).config.max_deliver
        self.ready = True
        while not self.stopping.is_set():
            try:
                batch = await subscription.fetch(self.settings.parallelism, timeout=1)
            except nats.errors.TimeoutError:
                continue
            await asyncio.gather(
                *(self.handle(message, jetstream, cache, max_deliver) for message in batch)
            )

    async def handle(self, message, jetstream, cache, max_deliver=MAX_DELIVER) -> None:
        try:
            request = QueueEvaluationRequest.model_validate_json(message.data)
        except ValidationError:
            logger.warning("Discarding malformed evaluation request")
            await message.term()
            return

        heartbeat = asyncio.create_task(self.extend_ack_wait(message))
        try:
            key = str(request.jobId)
            try:
                data = (await cache.get(key)).value
            except KeyNotFoundError:
                result = await self.evaluate_request(request)
                if result.status == "FAILED" and message.metadata.num_delivered < max_deliver:
                    await message.nak(delay=2)
                    return
                data = result.model_dump_json().encode()
                try:
                    await cache.create(key, data)
                except KeyWrongLastSequenceError:
                    data = (await cache.get(key)).value

            await jetstream.publish(RESULTS, data, headers={"Nats-Msg-Id": f"result:{key}"})
            await message.ack()
        except asyncio.CancelledError:
            with suppress(nats.errors.Error):
                await message.nak()
            raise
        except Exception as error:
            logger.warning("Evaluation delivery failed: %s", type(error).__name__)
            with suppress(nats.errors.Error):
                await message.nak(delay=2)
        finally:
            heartbeat.cancel()
            with suppress(asyncio.CancelledError):
                await heartbeat

    async def evaluate_request(self, request: EvaluationRequest) -> EvaluationResult:
        try:
            return await asyncio.to_thread(self.evaluator, request)
        except Exception as error:
            return EvaluationResult(
                jobId=request.jobId,
                status="FAILED",
                recommendation=None,
                finalReasons=[],
                tasksAssessment=[],
                questions=[],
                responseDraft=None,
                degraded=True,
                errors=[EvaluationError(code="pipeline", message=type(error).__name__)],
                usage=Usage(promptTokens=0, completionTokens=0),
                model=MODEL,
                evaluatorVersion=version("master-bot-evaluator"),
                durationMs=0,
            )

    @staticmethod
    async def extend_ack_wait(message) -> None:
        while True:
            await asyncio.sleep(30)
            with suppress(nats.errors.Error):
                await message.in_progress()
