package ru.yandex.masterbot.application.dialog;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.annotation.DirtiesContext;
import ru.yandex.masterbot.AbstractIntegrationTest;
import ru.yandex.masterbot.adapter.persistence.repository.ApplicationJpaRepository;
import ru.yandex.masterbot.adapter.persistence.repository.ChannelInboxJpaRepository;
import ru.yandex.masterbot.adapter.persistence.repository.DialogStateJpaRepository;
import ru.yandex.masterbot.adapter.persistence.repository.OutboxJpaRepository;
import ru.yandex.masterbot.domain.channel.Channel;
import ru.yandex.masterbot.domain.channel.ChannelUserRef;
import ru.yandex.masterbot.domain.channel.IncomingEvent;

@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
public class DialogServiceIntegrationTest extends AbstractIntegrationTest {
  @Autowired private DialogService dialogService;

  @Autowired private DialogStateJpaRepository stateRepository;

  @Autowired private ChannelInboxJpaRepository inboxRepository;

  @Autowired private ApplicationJpaRepository applicationRepository;

  @Autowired private OutboxJpaRepository outboxRepository;

  private final ChannelUserRef user =
      new ChannelUserRef(Channel.TELEGRAM, "user-1", "chat-1", "Ivan");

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

    dialogService.onEvent(event);

    var state1 =
        stateRepository.findById(
            new ru.yandex.masterbot.adapter.persistence.entity.DialogStateEntityId(
                "TELEGRAM", "chat-1"));
    assertThat(state1).isPresent();
    assertThat(state1.get().getState()).isEqualTo("ASKING");

    dialogService.onEvent(event);

    var state2 =
        stateRepository.findById(
            new ru.yandex.masterbot.adapter.persistence.entity.DialogStateEntityId(
                "TELEGRAM", "chat-1"));
    assertThat(state2).isPresent();
    assertThat(state2.get().getState()).isEqualTo("ASKING");
    assertThat(state2.get().getData().get("currentField"))
        .isEqualTo(state1.get().getData().get("currentField"));

    assertThat(applicationRepository.count()).isZero();
  }

  @Test
  void contextRestartRestoresDialogProgress() {
    IncomingEvent event1 =
        new IncomingEvent.Text(Channel.TELEGRAM, "update-1", user, "CRM для продаж");
    dialogService.onEvent(event1);

    var stateAfterStep1 =
        stateRepository
            .findById(
                new ru.yandex.masterbot.adapter.persistence.entity.DialogStateEntityId(
                    "TELEGRAM", "chat-1"))
            .orElseThrow();
    assertThat(stateAfterStep1.getData().get("answers")).asString().contains("CRM для продаж");

    IncomingEvent event2 =
        new IncomingEvent.Text(Channel.TELEGRAM, "update-2", user, "ООО Ромашка");
    dialogService.onEvent(event2);

    var stateAfterStep2 =
        stateRepository
            .findById(
                new ru.yandex.masterbot.adapter.persistence.entity.DialogStateEntityId(
                    "TELEGRAM", "chat-1"))
            .orElseThrow();
    assertThat(stateAfterStep2.getData().get("answers")).asString().contains("ООО Ромашка");
  }
}
