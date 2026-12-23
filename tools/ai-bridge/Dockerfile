FROM python:3.12-slim

ENV PYTHONDONTWRITEBYTECODE=1 \
    PYTHONUNBUFFERED=1 \
    PORT=8080 \
    LEDGER_PATH=/data/gemini-usage.json

WORKDIR /app
COPY tools/ai-bridge/api_designer.py tools/ai-bridge/bridge.py tools/ai-bridge/designer.py tools/ai-bridge/prompt.md /app/

RUN useradd --create-home --shell /usr/sbin/nologin app && \
    mkdir -p /data && chown app:app /data /app

USER app
EXPOSE 8080

HEALTHCHECK --interval=30s --timeout=5s --start-period=5s --retries=3 \
    CMD python3 -c "import os, urllib.request; urllib.request.urlopen('http://127.0.0.1:%s/health' % os.environ.get('PORT', '8080'), timeout=3)"

CMD ["python3", "/app/bridge.py", "--hosted"]
