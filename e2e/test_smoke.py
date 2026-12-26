"""Один проход по собранному стенду: заявка с лендинга доходит до оценки в чате менеджеров."""

import stand


def test_landing_application_is_evaluated():
    status, created = stand.intake()
    assert status == 201

    card, evaluation = stand.until(
        lambda: len(found := stand.managers_messages(created["number"])) == 2 and found
    )

    assert card.startswith("Новая заявка")
    assert evaluation.startswith("Оценка заявки")
    assert "[MOCK]" in evaluation
    assert stand.evaluation(created["id"])["status"] == "COMPLETED"
