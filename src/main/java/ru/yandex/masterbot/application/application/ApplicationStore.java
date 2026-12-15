package ru.yandex.masterbot.application.application;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import ru.yandex.masterbot.domain.Application;
import ru.yandex.masterbot.domain.ApplicationStatus;
import ru.yandex.masterbot.domain.brief.Brief;
import ru.yandex.masterbot.domain.requester.Requester;

public interface ApplicationStore {

  Application create(Brief brief, String source, Requester requester);

  Application create(
      Brief brief, String source, Requester requester, Map<String, Object> rawPayload);

  Optional<Application> findById(UUID id);

  Application transition(UUID id, ApplicationStatus target, String actor, String comment);
}
