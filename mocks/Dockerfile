FROM python:3.12-slim

ENV PYTHONUNBUFFERED=1
WORKDIR /app
COPY server.py ./

HEALTHCHECK --interval=5s --timeout=3s --start-period=5s --retries=5 \
    CMD ["python", "-c", "from urllib.request import urlopen; urlopen('http://127.0.0.1:8090/ctl', timeout=2).close()"]

CMD ["python", "server.py"]
