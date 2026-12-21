package ru.yandex.masterbot.application.application;

import java.util.UUID;
import ru.yandex.masterbot.domain.brief.Brief;
import ru.yandex.masterbot.domain.requester.Requester;

/** Неизменяемые данные созданной заявки для уведомлений. */
public record ApplicationCreated(
    UUID id, long number, String source, Brief brief, Requester requester) {}
