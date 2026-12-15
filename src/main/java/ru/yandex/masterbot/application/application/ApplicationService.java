package ru.yandex.masterbot.application.application;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import ru.yandex.masterbot.domain.Application;
import ru.yandex.masterbot.domain.ApplicationStatus;
import ru.yandex.masterbot.domain.brief.Brief;
import ru.yandex.masterbot.domain.requester.Requester;

@Service
public class ApplicationService {

  private final ApplicationStore applicationStore;

  public ApplicationService(ApplicationStore applicationStore) {
    this.applicationStore = applicationStore;
  }

  public Application create(Brief brief, String source, Requester requester) {
    return applicationStore.create(brief, source, requester);
  }

  public Application create(
      Brief brief, String source, Requester requester, Map<String, Object> rawPayload) {
    return applicationStore.create(brief, source, requester, rawPayload);
  }

  public Optional<Application> findById(UUID id) {
    return applicationStore.findById(id);
  }

  public Application transition(UUID id, ApplicationStatus target, String actor, String comment) {
    return applicationStore.transition(id, target, actor, comment);
  }
}
