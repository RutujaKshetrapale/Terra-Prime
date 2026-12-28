from fastapi.testclient import TestClient

from app.main import app

client = TestClient(app)


def test_health_endpoint_returns_up_in_mock_mode() -> None:
    response = client.get("/health")
    assert response.status_code == 200
    data = response.json()
    assert data["status"] == "UP"
    assert data["service"] == "ai-orchestrator-service"
    assert data["ai_provider"] == "mock"
    assert "X-Correlation-Id" in response.headers


def test_ai_status_propagates_correlation_id() -> None:
    response = client.get("/api/v1/ai/status", headers={"X-Correlation-Id": "corr-py-001"})
    assert response.status_code == 200
    data = response.json()
    assert data["correlation_id"] == "corr-py-001"
    assert data["vertex_required_locally"] is False
    assert response.headers["X-Correlation-Id"] == "corr-py-001"
