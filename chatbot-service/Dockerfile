FROM python:3.14-slim

COPY --from=ghcr.io/astral-sh/uv:0.6.6 /uv /uvx /bin/

ENV PYTHONDONTWRITEBYTECODE=1 \
    PYTHONUNBUFFERED=1 \
    UV_COMPILE_BYTECODE=1 \
    UV_LINK_MODE=copy \
    LANGSMITH_TRACING=false

WORKDIR /app

RUN groupadd -g 10001 chatbot && \
    useradd -u 10001 -g chatbot -m -s /usr/sbin/nologin chatbot

COPY pyproject.toml uv.lock .python-version ./
RUN uv sync --frozen --no-dev --no-install-project

COPY alembic.ini ./
COPY migrations ./migrations
COPY app ./app
COPY knowledge ./knowledge
COPY scripts ./scripts

RUN chown -R chatbot:chatbot /app

USER 10001:10001

EXPOSE 8089

CMD ["sh", "-c", "uv run --no-sync alembic upgrade head && exec uv run --no-sync uvicorn app.main:create_default_app --factory --host 0.0.0.0 --port 8089"]
