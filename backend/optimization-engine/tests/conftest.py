import pytest

from app.core.config import settings


@pytest.fixture(autouse=True)
def disable_real_routing_api(monkeypatch):
    monkeypatch.setattr(settings, "ors_api_key", "")


@pytest.fixture(scope="module")
def anyio_backend():
    return "asyncio"
