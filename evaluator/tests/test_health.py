from fastapi.testclient import TestClient

from brief_service.main import app
from brief_service.worker import EvaluationWorker


def test_health_endpoint_returns_ok():
    with TestClient(app) as client:
        response = client.get("/healthz")

    assert response.status_code == 200
    assert response.json() == {"status": "ok"}


def test_health_returns_503_until_queue_is_ready(monkeypatch):
    async def disconnected(worker):
        await worker.stopping.wait()

    monkeypatch.setenv("NATS_URL", "nats://localhost:4222")
    monkeypatch.setattr(EvaluationWorker, "run", disconnected)
    with TestClient(app) as client:
        assert client.get("/healthz").status_code == 503
