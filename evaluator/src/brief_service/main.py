import asyncio
import os
from contextlib import asynccontextmanager, suppress

from fastapi import FastAPI, HTTPException, Request

from brief_service.evaluation_contract import EvaluationRequest, EvaluationResult
from brief_service.pipeline import evaluate
from brief_service.worker import EvaluationWorker, WorkerSettings


@asynccontextmanager
async def lifespan(app: FastAPI):
    url = os.getenv("NATS_URL")
    app.state.worker = None
    if not url:
        yield
        return
    settings = WorkerSettings(url, int(os.getenv("EVALUATOR_PARALLELISM", "1")))
    worker = EvaluationWorker(settings)
    app.state.worker = worker
    task = asyncio.create_task(worker.run())
    try:
        yield
    finally:
        worker.stopping.set()
        try:
            await asyncio.wait_for(task, timeout=25)
        except TimeoutError:
            pass
        except asyncio.CancelledError:
            with suppress(asyncio.CancelledError):
                await task
            raise


app = FastAPI(lifespan=lifespan)


@app.get("/healthz")
def health(request: Request) -> dict[str, str]:
    worker = request.app.state.worker
    if worker is not None and not worker.healthy():
        raise HTTPException(status_code=503, detail="NATS worker unavailable")
    return {"status": "ok"}


@app.post("/v1/evaluations")
def create_evaluation(request: EvaluationRequest) -> EvaluationResult:
    return evaluate(request)
