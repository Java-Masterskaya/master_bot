"""Сквозные сценарии. Стенд: docker compose --env-file .env.mock --profile mock up --build --wait"""

import json
import uuid

import pytest
import stand

ANSWERS = [
    "Бот для школы",
    "Школа 5",
    "Нужен бот, который принимает заявки родителей на кружки.",
    "Рабочий бот с записью",
    "нет",
    "до мая",
    stand.CONTACT,
]


@pytest.fixture(autouse=True)
def healthy_services():
    stand.fail()
    yield
    stand.fail()


def test_landing_application_reaches_managers_with_evaluation():
    key = str(uuid.uuid4())
    status, created = stand.intake(key=key)
    assert status == 201
    stand.until(lambda: len(stand.managers_messages(created["number"])) == 2)

    assert stand.intake(key=key) == (200, created)
    assert stand.intake({**stand.BRIEF, "deadlineText": "завтра"}, key=key)[0] == 422

    _, card = stand.admin("GET", f"/applications/{created['id']}")
    assert (card["source"], card["status"]) == ("LANDING", "NEW")
    assert card["evaluation"]["status"] == "COMPLETED"
    assert card["evaluation"]["recommendation"] == "accept"
    assert card["evaluation"]["questions"] and card["evaluation"]["draftResponse"]
    assert card["evaluation"]["totalTokens"] == 480
    assert len(stand.managers_messages(created["number"])) == 2
    assert stand.CONTACT not in json.dumps(stand.mocks()["llm"])


def test_incomplete_landing_application_lists_missing_fields():
    body = {name: stand.BRIEF[name] for name in ("productDescription", "customerContact")}

    status, problem = stand.intake(body)

    assert status == 422
    assert {error["field"] for error in problem["fieldErrors"]} == set(stand.BRIEF) - set(body)


def test_tokens_open_only_their_own_api():
    assert stand.admin("GET", "/applications", token=stand.INTAKE_TOKEN)[0] == 401
    assert stand.intake(token=stand.ADMIN_TOKEN)[0] == 401


@pytest.mark.parametrize("channel", ["telegram", "yandex360"])
def test_dialog_application_and_status_change(channel):
    user = str(uuid.uuid4().int % 10**9)

    def replies():
        return stand.messages(user, channel)

    def say(**event):
        count = len(replies())
        stand.mocks(channel=channel, user=user, **event)
        stand.until(lambda: len(replies()) > count)

    say(text="/start")
    stand.until(lambda: any("Как называется проект" in reply["text"] for reply in replies()))
    for answer in ANSWERS:
        say(text=answer)
    submit = stand.until(
        lambda: [
            button
            for reply in replies()
            for button in reply["buttons"]
            if (button.get("text") or button.get("title")) == "Отправить"
        ]
    )[-1]
    say(button=submit)

    accepted = stand.until(lambda: [r for r in replies() if "Заявка принята" in r["text"]])[0]
    number = int(accepted["text"].split("№")[1].rstrip("."))
    stand.until(lambda: len(stand.managers_messages(number)) == 2)
    _, page = stand.admin("GET", f"/applications?source={channel.upper()}&limit=100")
    application = next(item for item in page["items"] if item["number"] == number)
    path = f"/applications/{application['id']}/transitions"

    assert stand.admin("POST", path, {"status": "ACCEPTED", "comment": "рано"})[0] == 422
    change = {"status": "IN_REVIEW", "comment": "Смотрим"}
    assert stand.admin("POST", path, change)[0] == 200
    assert stand.admin("POST", path, change)[0] == 200

    stand.until(lambda: [r for r in replies() if "Смотрим" in r["text"]])
    stand.until(lambda: len(stand.managers_messages(number)) == 3)
    assert len([r for r in replies() if "Смотрим" in r["text"]]) == 1
    assert len([r for r in replies() if "Заявка принята" in r["text"]]) == 1


def test_failed_evaluation_can_be_restarted():
    stand.fail("llm")
    _, created = stand.intake()
    stand.until(lambda: stand.evaluation(created["id"])["status"] == "FAILED")
    stand.until(
        lambda: any("Не удалось" in text for text in stand.managers_messages(created["number"]))
    )

    stand.fail()
    assert stand.admin("POST", f"/applications/{created['id']}/evaluations")[0] == 202

    stand.until(lambda: stand.evaluation(created["id"])["status"] == "COMPLETED")
    _, stats = stand.admin("GET", "/stats")
    assert stats["applicationsByRecommendation"]["accept"] >= 1
    assert stats["totalTokens"] >= 480


def test_evaluation_waits_for_stopped_evaluator():
    stand.compose("stop", "evaluator")
    try:
        status, created = stand.intake()
        assert status == 201
        stand.until(lambda: len(stand.managers_messages(created["number"])) == 1)
        assert stand.evaluation(created["id"])["status"] == "PENDING"
    finally:
        stand.compose("start", "evaluator")

    stand.until(lambda: stand.evaluation(created["id"])["status"] == "COMPLETED")


def test_late_result_is_delivered_after_watchdog_timeout():
    restart_app(EVALUATION_TIMEOUT_MINUTES="1")
    stand.compose("stop", "evaluator")
    try:
        _, created = stand.intake()
        stand.until(lambda: stand.evaluation(created["id"])["status"] == "FAILED", timeout=150)
        assert stand.evaluation(created["id"])["lastError"] == "Evaluation timeout"
    finally:
        stand.compose("start", "evaluator")

    stand.until(lambda: stand.evaluation(created["id"])["status"] == "COMPLETED")
    stand.until(lambda: len(stand.managers_messages(created["number"])) == 2)
    restart_app()


def test_messages_survive_five_minute_messenger_outage():
    stand.fail("telegram")
    _, created = stand.intake()
    stand.until(lambda: stand.evaluation(created["id"])["status"] == "COMPLETED")
    stand.time.sleep(300)
    assert stand.managers_messages(created["number"]) == []

    stand.fail()

    stand.until(lambda: len(stand.managers_messages(created["number"])) == 2, timeout=330)
    stand.time.sleep(10)
    assert len(stand.managers_messages(created["number"])) == 2


def test_application_is_accepted_while_nats_is_down():
    stand.compose("stop", "nats")
    try:
        stand.compose("restart", "app")
        stand.until(stand.health)
        status, created = stand.intake()
        assert status == 201
        stand.until(lambda: len(stand.managers_messages(created["number"])) == 1)
        assert stand.health() == 503
    finally:
        stand.compose("start", "nats")

    stand.until(lambda: stand.evaluation(created["id"])["status"] == "COMPLETED", timeout=180)
    stand.until(lambda: stand.health() == 200)


def test_service_works_without_nats_when_evaluation_is_disabled():
    stand.compose("stop", "nats")
    try:
        restart_app(EVALUATION_ENABLED="false")
        status, created = stand.intake()
        assert status == 201
        stand.until(lambda: len(stand.managers_messages(created["number"])) == 1)
        assert stand.evaluation(created["id"]) is None
    finally:
        stand.compose("start", "nats")
        restart_app()


def test_logs_contain_no_secrets():
    # Предыдущие тесты пересоздают контейнер вместе с логом, поэтому сначала наполняем его.
    _, created = stand.intake()
    stand.until(lambda: len(stand.managers_messages(created["number"])) == 2)
    stand.mocks(channel="telegram", user="777", text=stand.CONTACT)
    stand.until(lambda: stand.messages("777"))

    logs = stand.compose("logs", "--no-color", "app", "evaluator")
    assert "logger_name" in logs
    leaks = [stand.CONTACT, "mock-telegram-token", "mock-yandex-token", "mock-llm-key"]
    leaks += [stand.ADMIN_TOKEN, stand.INTAKE_TOKEN]

    assert [secret for secret in leaks if secret in logs] == []


def restart_app(**env):
    stand.compose("up", "-d", "--no-deps", "--no-build", "--force-recreate", "app", **env)
    stand.until(lambda: stand.health() == 200)
