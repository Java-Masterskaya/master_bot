package ru.yandex.masterbot.application.dialog;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;
import ru.yandex.masterbot.adapter.persistence.entity.embeddable.DialogStateId;
import ru.yandex.masterbot.adapter.persistence.repository.ApplicationJpaRepository;
import ru.yandex.masterbot.adapter.persistence.repository.ChannelInboxJpaRepository;
import ru.yandex.masterbot.adapter.persistence.repository.DialogStatesJpaRepository;
import ru.yandex.masterbot.adapter.persistence.repository.OutboxJpaRepository;
import ru.yandex.masterbot.application.channel.IncomingEventProcessor;
import ru.yandex.masterbot.domain.channel.Channel;
import ru.yandex.masterbot.domain.channel.ChannelUserRef;
import ru.yandex.masterbot.domain.channel.IncomingEvent;
import ru.yandex.masterbot.test.AbstractIntegrationTest;

@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@TestPropertySource(
    properties = {
      "app.channels.telegram.enabled=true",
      "app.channels.telegram.mode=WEBHOOK",
      "app.channels.telegram.base-url=http://localhost",
      "app.channels.telegram.token=test-telegram-token",
      "app.channels.telegram.webhook.url=https://example.com/webhook",
      "app.channels.telegram.webhook.secret-token=test-secret-token"
    })
public class DialogServiceIntegrationTest extends AbstractIntegrationTest {
  @Autowired private IncomingEventProcessor processor;

  @Autowired private DialogStateStore stateStore;

  @Autowired private DialogStatesJpaRepository stateRepository;

  @Autowired private ChannelInboxJpaRepository inboxRepository;

  @Autowired private ApplicationJpaRepository applicationRepository;

  @Autowired private OutboxJpaRepository outboxRepository;

  private final ChannelUserRef user =
      new ChannelUserRef(Channel.TELEGRAM, "user-1", "chat-1", "Ivan");
  private final DialogKey key = new DialogKey(Channel.TELEGRAM, "user-1");
  private final DialogStateId stateId = new DialogStateId("TELEGRAM", "user-1");

  @BeforeEach
  void clean() {
    outboxRepository.deleteAll();
    applicationRepository.deleteAll();
    stateRepository.deleteAll();
    inboxRepository.deleteAll();
  }

  @Test
  void sameUpdateIdDoesNotAdvanceDialogOrCreateSecondApplication() {
    IncomingEvent event =
        new IncomingEvent.Text(Channel.TELEGRAM, "update-123", user, "Мой крутой проект");

    assertThat(processor.process(event)).isEqualTo(IncomingEventProcessor.Outcome.PROCESSED);

    var state1 = stateRepository.findById(stateId);
    assertThat(state1).isPresent();
    assertThat(state1.get().getState()).isEqualTo("ASKING");

    assertThat(processor.process(event)).isEqualTo(IncomingEventProcessor.Outcome.PROCESSED);

    var state2 = stateRepository.findById(stateId);
    assertThat(state2).isPresent();
    assertThat(state2.get().getState()).isEqualTo("ASKING");
    assertThat(state2.get().getData().get("currentField"))
        .isEqualTo(state1.get().getData().get("currentField"));

    assertThat(applicationRepository.count()).isZero();
  }

  @Test
  void dialogProgressPersistsAcrossEvents() {
    IncomingEvent event1 =
        new IncomingEvent.Text(Channel.TELEGRAM, "update-1", user, "CRM для продаж");
    assertThat(processor.process(event1)).isEqualTo(IncomingEventProcessor.Outcome.PROCESSED);

    var stateAfterStart = stateRepository.findById(stateId).orElseThrow();
    assertThat(stateAfterStart.getState()).isEqualTo("ASKING");
    assertThat(stateAfterStart.getData().get("answers")).isEqualTo(Map.of());

    IncomingEvent event2 =
        new IncomingEvent.Text(Channel.TELEGRAM, "update-2", user, "CRM для продаж");
    assertThat(processor.process(event2)).isEqualTo(IncomingEventProcessor.Outcome.PROCESSED);

    var stateAfterStep2 = stateRepository.findById(stateId).orElseThrow();
    assertThat(stateAfterStep2.getData().get("answers")).asString().contains("CRM для продаж");

    IncomingEvent event3 =
        new IncomingEvent.Text(Channel.TELEGRAM, "update-3", user, "ООО Ромашка");
    assertThat(processor.process(event3)).isEqualTo(IncomingEventProcessor.Outcome.PROCESSED);

    var stateAfterStep3 = stateRepository.findById(stateId).orElseThrow();
    assertThat(stateAfterStep3.getData().get("answers")).asString().contains("ООО Ромашка");
  }
}
