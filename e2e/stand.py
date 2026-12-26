"""Доступ к стенду, поднятому с профилем mock."""

import json
import os
import shlex
import subprocess
import time
import urllib.error
import urllib.request
import uuid

APP = os.getenv("E2E_APP_URL", "http://127.0.0.1:8080")
MOCKS = os.getenv("E2E_MOCKS_URL", "http://127.0.0.1:8090")
COMPOSE = os.getenv("E2E_COMPOSE", "docker compose --env-file .env.mock --profile mock")
ADMIN_TOKEN = "local-admin-token"
INTAKE_TOKEN = "local-intake-token"
MANAGERS_CHAT = "-500"
CONTACT = "secret.client@example.com"
BRIEF = {
    "projectName": "CRM для отдела продаж",
    "customerOrganization": "ООО Ромашка",
    "productDescription": "Нужна CRM-система для автоматизации отдела продаж и учёта клиентов.",
    "expectedResultMvp": "Автоматизация обработки заявок",
    "techStackRequirements": "Java",
    "deadlineText": "3 месяца",
    "customerContact": CONTACT,
}

OPENER = urllib.request.build_opener(urllib.request.ProxyHandler({}))


def http(method, url, body=None, headers=None):
    request = urllib.request.Request(
        url,
        method=method,
        data=None if body is None else json.dumps(body).encode(),
        headers={"Content-Type": "application/json", **(headers or {})},
    )
    try:
        with OPENER.open(request, timeout=20) as response:
            return response.status, json.loads(response.read() or b"null")
    except urllib.error.HTTPError as error:
        return error.code, json.loads(error.read() or b"null")


def admin(method, path, body=None, token=ADMIN_TOKEN):
    headers = {"Authorization": f"Bearer {token}", "X-Actor": "e2e"}
    return http(method, f"{APP}/api/v1{path}", body, headers)


def intake(body=None, key=None, token=INTAKE_TOKEN):
    headers = {"Authorization": f"Bearer {token}", "Idempotency-Key": key or str(uuid.uuid4())}
    return http("POST", f"{APP}/api/v1/intake/applications", body or BRIEF, headers)


def health():
    try:
        return http("GET", f"{APP}/actuator/health")[0]
    except OSError:
        return None


def evaluation(application_id):
    return admin("GET", f"/applications/{application_id}")[1]["evaluation"]


def mocks(**body):
    return http("POST" if body else "GET", f"{MOCKS}/ctl", body or None)[1]


def fail(*services):
    mocks(fail=list(services))


def messages(chat_id, channel="telegram"):
    sent = mocks()["sent"]
    return [m for m in sent if m["chat_id"] == str(chat_id) and m["channel"] == channel]


def managers_messages(number):
    """Сообщения чата менеджеров об одной заявке."""
    marks = (f"№{number}\n", f"№{number}:", f"№{number} ")
    return [
        m["text"]
        for m in messages(MANAGERS_CHAT)
        if any(mark in m["text"] + "\n" for mark in marks)
    ]


def until(probe, timeout=60, step=0.5):
    """Ждёт непустого ответа и возвращает его."""
    deadline = time.time() + timeout
    while time.time() < deadline:
        value = probe()
        if value:
            return value
        time.sleep(step)
    raise AssertionError(f"Не дождались за {timeout} с")


def compose(*args, **env):
    result = subprocess.run(
        [*shlex.split(COMPOSE), *args],
        check=False,
        capture_output=True,
        text=True,
        env={**os.environ, **env},
    )
    assert result.returncode == 0, result.stderr
    return result.stdout
