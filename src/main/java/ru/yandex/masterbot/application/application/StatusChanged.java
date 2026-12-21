package ru.yandex.masterbot.application.application;

import java.util.UUID;
import ru.yandex.masterbot.domain.ApplicationStatus;
import ru.yandex.masterbot.domain.requester.Requester;

/** Данные фактического перехода статуса. */
public record StatusChanged(
    UUID id,
    long number,
    ApplicationStatus status,
    String comment,
    long version,
    Requester requester) {}
