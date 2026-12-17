from collections.abc import Iterator
from contextlib import contextmanager
from contextvars import ContextVar
from time import perf_counter

turn_timings: ContextVar[dict[str, float] | None] = ContextVar("turn_timings", default=None)


@contextmanager
def measure_stage(stage: str) -> Iterator[None]:
    timings = turn_timings.get()
    started = perf_counter()
    try:
        yield
    finally:
        if timings is not None:
            elapsed = (perf_counter() - started) * 1000
            timings[stage] = round(timings.get(stage, 0.0) + elapsed, 2)
