package ru.yandex.masterbot.application.application;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.yandex.masterbot.domain.Application;
import ru.yandex.masterbot.domain.ApplicationStatus;
import ru.yandex.masterbot.domain.brief.Brief;
import ru.yandex.masterbot.domain.requester.Requester;
import ru.yandex.masterbot.port.ApplicationDetailsQuery;

@Service
public class ApplicationService {

  private final ApplicationStore applicationStore;

  private final ApplicationDetailsQuery detailsQuery;
  private final ApplicationEventPublisher events;

  public ApplicationService(
      ApplicationStore applicationStore,
      ApplicationDetailsQuery detailsQuery,
      ApplicationEventPublisher events) {
    this.applicationStore = applicationStore;
    this.detailsQuery = detailsQuery;
    this.events = events;
  }

  @Transactional
  public Application create(Brief brief, String source, Requester requester) {
    Application application = applicationStore.create(brief, source, requester);
    events.publishEvent(
        new ApplicationCreated(application.id(), application.number(), source, brief, requester));
    return application;
  }

  @Transactional
  public Application create(
      Brief brief, String source, Requester requester, Map<String, Object> rawPayload) {
    Application application = applicationStore.create(brief, source, requester, rawPayload);
    events.publishEvent(
        new ApplicationCreated(application.id(), application.number(), source, brief, requester));
    return application;
  }

  public Optional<Application> findById(UUID id) {
    return applicationStore.findById(id);
  }

  @Transactional
  public Application transition(UUID id, ApplicationStatus target, String actor, String comment) {
    Optional<ApplicationDetailsQuery.Details> details = detailsQuery.findDetails(id);
    Application application = applicationStore.transition(id, target, actor, comment);
    ApplicationDetailsQuery.Details before =
        details.orElseThrow(() -> new IllegalStateException("Application details missing"));
    if (before.status() != application.status()) {
      events.publishEvent(
          new StatusChanged(
              id,
              application.number(),
              application.status(),
              comment,
              application.version(),
              before.requester()));
    }
    return application;
  }
}
