# OliveSmart ML Service (CPU inference by default)
FROM python:3.11-slim

ENV PYTHONDONTWRITEBYTECODE=1 \
    PYTHONUNBUFFERED=1 \
    OLIVE_ML_HOST=0.0.0.0 \
    OLIVE_ML_PORT=8085 \
    OLIVE_ML_DEVICE=cpu \
    OLIVE_ML_TORCH_THREADS=2 \
    OLIVE_ML_ARTIFACTS_DIR=/app/artifacts/v5 \
    OLIVE_ML_HASH_MANIFEST=/app/artifact_sha256.json

WORKDIR /app

RUN apt-get update && apt-get install -y --no-install-recommends libgomp1 \
    && rm -rf /var/lib/apt/lists/*

COPY requirements.txt .
RUN pip install --no-cache-dir --extra-index-url https://download.pytorch.org/whl/cpu -r requirements.txt

COPY app ./app

# Mount read-only V5 artifacts and artifact_sha256.json at runtime rather than baking model weights into the image.
RUN useradd --create-home --uid 10001 olivesmart
USER olivesmart

EXPOSE 8085

HEALTHCHECK --interval=30s --timeout=5s --start-period=20s --retries=3 \
    CMD python -c "import urllib.request; urllib.request.urlopen('http://127.0.0.1:8085/health', timeout=3)" || exit 1

CMD ["uvicorn", "app.main:app", "--host", "0.0.0.0", "--port", "8085"]
