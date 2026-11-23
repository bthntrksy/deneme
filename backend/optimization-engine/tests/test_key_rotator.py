import pytest
from app.core.key_rotator import APIKeyRotator, AllKeysExhaustedError


def test_rotates_after_19_requests_and_exhausts_at_57():
    rotator = APIKeyRotator(
        keys=["dummy-key-1", "dummy-key-2", "dummy-key-3"],
        max_requests_per_key=19,
    )

    for _ in range(19):
        assert rotator.get_key() == "dummy-key-1"

    for _ in range(19):
        assert rotator.get_key() == "dummy-key-2"

    for _ in range(19):
        assert rotator.get_key() == "dummy-key-3"

    with pytest.raises(AllKeysExhaustedError):
        rotator.get_key()


def test_mark_key_exhausted_skips_immediately():
    rotator = APIKeyRotator(
        keys=["dummy-key-1", "dummy-key-2"],
        max_requests_per_key=19,
    )

    assert rotator.get_key() == "dummy-key-1"
    rotator.mark_key_exhausted("dummy-key-1")
    assert rotator.get_key() == "dummy-key-2"


def test_status_hides_actual_keys():
    rotator = APIKeyRotator(
        keys=["secret-dummy-1", "secret-dummy-2"],
        max_requests_per_key=19,
    )
    rotator.get_key()
    status = rotator.get_status()

    assert status["total_keys"] == 2
    assert status["used_requests"] == 1
    assert status["remaining_requests"] == 37
    assert "secret-dummy-1" not in str(status)