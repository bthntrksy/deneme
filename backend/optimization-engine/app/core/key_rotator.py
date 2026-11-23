from datetime import date
from threading import Lock
from app.core.config import settings


class AllKeysExhaustedError(RuntimeError):
    """Tanimli tum API anahtarlari gunluk limitine ulastiginda firlatilir."""


class APIKeyRotator:
    def __init__(self, keys: list[str], max_requests_per_key: int = 19) -> None:
        self._keys = [k.strip() for k in keys if k.strip()]
        self._max_requests = max_requests_per_key
        self._counts: list[int] = [0] * len(self._keys)
        self._current_index: int = 0
        self._usage_date: date = date.today()
        self._lock = Lock()

    def _reset_if_new_day(self) -> None:
        today = date.today()
        if today != self._usage_date:
            self._counts = [0] * len(self._keys)
            self._current_index = 0
            self._usage_date = today

    def get_key(self) -> str:
        with self._lock:
            self._reset_if_new_day()

            if not self._keys:
                raise AllKeysExhaustedError(
                    "Tanimli LLM API anahtari bulunamadi (.env dosyasini kontrol edin)."
                )

            total_keys = len(self._keys)
            for _ in range(total_keys):
                if self._counts[self._current_index] < self._max_requests:
                    key = self._keys[self._current_index]
                    self._counts[self._current_index] += 1

                    # 19. istek tamamlandiysa bir sonraki istek icin sonraki anahtara gec
                    if self._counts[self._current_index] >= self._max_requests:
                        self._current_index = (self._current_index + 1) % total_keys
                    return key

                self._current_index = (self._current_index + 1) % total_keys

            raise AllKeysExhaustedError(
                "Tum API anahtarlari gunluk limitine (anahtar basina "
                f"{self._max_requests} istek) ulasti."
            )

    def mark_key_exhausted(self, key: str) -> None:
        """Saglayici 429 (rate limit) donerse anahtari hemen tukenmis sayar."""
        with self._lock:
            self._reset_if_new_day()
            if key in self._keys:
                idx = self._keys.index(key)
                self._counts[idx] = self._max_requests
                if self._current_index == idx:
                    self._current_index = (idx + 1) % len(self._keys)

    def get_status(self) -> dict:
        """Anahtarlarin kendisini gizleyerek sadece kullanim ozetini dondurur."""
        with self._lock:
            self._reset_if_new_day()
            total_capacity = len(self._keys) * self._max_requests
            used_total = sum(self._counts)
            return {
                "date": self._usage_date.isoformat(),
                "total_keys": len(self._keys),
                "max_requests_per_key": self._max_requests,
                "active_key_slot": self._current_index + 1 if self._keys else 0,
                "used_requests": used_total,
                "remaining_requests": max(0, total_capacity - used_total),
            }


llm_key_rotator = APIKeyRotator(
    keys=settings.parsed_llm_keys,
    max_requests_per_key=settings.llm_max_requests_per_key,
)