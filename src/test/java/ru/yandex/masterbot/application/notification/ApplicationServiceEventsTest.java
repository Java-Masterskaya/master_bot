package ru.yandex.masterbot.application.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import ru.yandex.masterbot.application.application.ApplicationCreated;
import ru.yandex.masterbot.application.application.ApplicationService;
import ru.yandex.masterbot.application.application.ApplicationStore;
import ru.yandex.masterbot.application.application.StatusChanged;
import ru.yandex.masterbot.domain.Application;
import ru.yandex.masterbot.domain.ApplicationStatus;
import ru.yandex.masterbot.domain.brief.Brief;
import ru.yandex.masterbot.domain.requester.Requester;
import ru.yandex.masterbot.port.ApplicationDetailsQuery;

class ApplicationServiceEventsTest {
  private final ApplicationStore store = mock(ApplicationStore.class);
  private final ApplicationDetailsQuery details = mock(ApplicationDetailsQuery.class);
  private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
  private final ApplicationService service = new ApplicationService(store, details, events);
  private final Requester requester = new Requester("telegram", "user", "chat", "Name");
  private final Application original = Application.create(UUID.randomUUID(), 42, "DIALOG");

  @Test
  void publishesCreationDataFromBothOverloads() {
    Brief brief = NotificationTestData.brief();
    when(store.create(brief, "DIALOG", requester)).thenReturn(original);
    assertThat(service.create(brief, "DIALOG", requester)).isEqualTo(original);
    verify(events)
        .publishEvent(new ApplicationCreated(original.id(), 42, "DIALOG", brief, requester));
    Map<String, Object> raw = Map.of("extra", "value");
    Application landing = Application.create(UUID.randomUUID(), 43, "LANDING");
    when(store.create(brief, "LANDING", null, raw)).thenReturn(landing);
    assertThat(service.create(brief, "LANDING", null, raw)).isEqualTo(landing);
    verify(events).publishEvent(new ApplicationCreated(landing.id(), 43, "LANDING", brief, null));
  }

  @Test
  void publishesStatusWithStoredRequesterCommentAndReturnedVersion() {
    givenDetails();
    Application changed =
        Application.restore(original.id(), 42, "DIALOG", ApplicationStatus.IN_REVIEW, 1, List.of());
    when(store.transition(original.id(), ApplicationStatus.IN_REVIEW, "manager", "comment"))
        .thenReturn(changed);
    service.transition(original.id(), ApplicationStatus.IN_REVIEW, "manager", "comment");
    verify(events)
        .publishEvent(
            new StatusChanged(
                original.id(), 42, ApplicationStatus.IN_REVIEW, "comment", 1, requester));
  }

  @Test
  void doesNotPublishForUnchangedStatus() {
    givenDetails();
    when(store.transition(original.id(), ApplicationStatus.NEW, "manager", null))
        .thenReturn(original);
    service.transition(original.id(), ApplicationStatus.NEW, "manager", null);
    verifyNoInteractions(events);
  }

  private void givenDetails() {
    when(details.findDetails(original.id()))
        .thenReturn(
            Optional.of(
                new ApplicationDetailsQuery.Details(
                    original.id(),
                    42,
                    "DIALOG",
                    requester,
                    NotificationTestData.brief(),
                    Map.of(),
                    ApplicationStatus.NEW,
                    List.of(),
                    null,
                    0,
                    null,
                    null)));
  }
}
