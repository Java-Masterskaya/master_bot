import asyncio
import json
from pathlib import Path
from uuid import uuid4

import nats
import pytest
from jsonschema import Draft202012Validator
from nats.js.api import AckPolicy, ConsumerConfig, StreamConfig
from testcontainers.core.container import DockerContainer
from testcontainers.core.wait_strategies import LogMessageWaitStrategy

from brief_service.evaluation_contract import EvaluationRequest, EvaluationResult, Usage
from brief_service.worker import (
    DURABLE,
    REQUESTS,
    RESULT_CACHE,
    RESULTS,
    STREAM,
    EvaluationWorker,
    WorkerSettings,
)

CONTRACTS = Path(__file__).resolve().parents[2] / "contracts" / "eval"


@pytest.fixture(scope="module")
def nats_url():
    container = (
        DockerContainer("nats:2-alpine")
        .with_command("-js")
        .with_exposed_ports(4222)
        .waiting_for(LogMessageWaitStrategy("Server is ready"))
    )
    with container as server:
        yield f"nats://{server.get_container_host_ip()}:{server.get_exposed_port(4222)}"


def new_request():
    return EvaluationRequest(
        schemaVersion="1.0", jobId=uuid4(), applicationId=uuid4(), text="Example briefing."
    )


def success(request):
    return EvaluationResult(
        jobId=request.jobId,
        status="DONE",
        recommendation="accept",
        finalReasons=[],
        tasksAssessment=[],
        questions=[],
        responseDraft=None,
        degraded=False,
        errors=[],
        usage=Usage(promptTokens=0, completionTokens=0),
        model="fake",
        evaluatorVersion="test",
        durationMs=1,
    )


def test_redelivery_after_worker_dies_and_result_is_published_once(nats_url):
    async def scenario():
        client = await nats.connect(nats_url)
        js = client.jetstream()
        await js.add_stream(
            StreamConfig(name=STREAM, subjects=[REQUESTS, RESULTS], duplicate_window=600)
        )
        await js.add_consumer(
            STREAM,
            ConsumerConfig(
                durable_name=DURABLE,
                filter_subject=REQUESTS,
                ack_policy=AckPolicy.EXPLICIT,
                ack_wait=1,
                max_deliver=3,
            ),
        )
        received_calls = []

        def fake(request):
            received_calls.append(request.jobId)
            return success(request)

        request = new_request()
        data = request.model_dump_json().encode()
        await js.publish(REQUESTS, data, headers={"Nats-Msg-Id": str(request.jobId)})
        crashed = await nats.connect(nats_url)
        abandoned = await crashed.jetstream().pull_subscribe(REQUESTS, durable=DURABLE, stream=STREAM)
        first, = await abandoned.fetch(1, timeout=5)
        assert first.metadata.num_delivered == 1
        await crashed.close()

        results = await js.pull_subscribe(RESULTS, durable="test-results", stream=STREAM)
        worker = EvaluationWorker(WorkerSettings(nats_url), fake)
        task = asyncio.create_task(worker.run())
        try:
            response, = await results.fetch(1, timeout=12)
            assert EvaluationResult.model_validate_json(response.data) == success(request)
            await response.ack()
            await js.publish(REQUESTS, data)
            with pytest.raises(nats.errors.TimeoutError):
                await results.fetch(1, timeout=2)
            assert received_calls == [request.jobId]
        finally:
            worker.stopping.set()
            await asyncio.wait_for(task, timeout=10)
            await js.delete_key_value(RESULT_CACHE)
            await js.delete_stream(STREAM)
            await client.close()

    asyncio.run(scenario())


def test_final_attempt_publishes_failed_result(nats_url):
    async def scenario():
        client = await nats.connect(nats_url)
        js = client.jetstream()
        await js.add_stream(StreamConfig(name=STREAM, subjects=[REQUESTS, RESULTS]))
        requests = new_request()
        result_subscription = await js.pull_subscribe(RESULTS, durable="test-results", stream=STREAM)
        attempts = []

        def failing(request):
            attempts.append(request.jobId)
            raise RuntimeError("model unavailable")

        worker = EvaluationWorker(WorkerSettings(nats_url), failing)
        task = asyncio.create_task(worker.run())
        try:
            await js.publish(REQUESTS, requests.model_dump_json().encode())
            response, = await result_subscription.fetch(1, timeout=15)
            result = EvaluationResult.model_validate_json(response.data)
            assert result.jobId == requests.jobId
            assert result.status == "FAILED"
            assert result.errors[0].code == "pipeline"
            assert attempts == [requests.jobId] * 3
            await response.ack()
        finally:
            worker.stopping.set()
            await asyncio.wait_for(task, timeout=10)
            await js.delete_key_value(RESULT_CACHE)
            await js.delete_stream(STREAM)
            await client.close()

    asyncio.run(scenario())


def test_worker_accepts_contract_request_and_answers_by_result_schema(nats_url):
    async def scenario():
        client = await nats.connect(nats_url)
        js = client.jetstream()
        await js.add_stream(StreamConfig(name=STREAM, subjects=[REQUESTS, RESULTS]))
        results = await js.pull_subscribe(RESULTS, durable="test-results", stream=STREAM)
        received = []

        def fake(request):
            received.append(request)
            return success(request)

        worker = EvaluationWorker(WorkerSettings(nats_url), fake)
        task = asyncio.create_task(worker.run())
        try:
            example = (CONTRACTS / "examples" / "request.success.json").read_bytes()
            await js.publish(REQUESTS, example)
            response, = await results.fetch(1, timeout=12)
            assert received[0].model_dump(mode="json") == json.loads(example)
            schema = json.loads((CONTRACTS / "eval.results.v1.json").read_text(encoding="utf-8"))
            Draft202012Validator(schema).validate(json.loads(response.data))
        finally:
            worker.stopping.set()
            await asyncio.wait_for(task, timeout=10)
            await js.delete_key_value(RESULT_CACHE)
            await js.delete_stream(STREAM)
            await client.close()

    asyncio.run(scenario())
