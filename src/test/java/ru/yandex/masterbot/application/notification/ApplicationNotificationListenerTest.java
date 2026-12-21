package ru.yandex.masterbot.application.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import ru.yandex.masterbot.application.application.ApplicationCreated;
import ru.yandex.masterbot.application.application.StatusChanged;
import ru.yandex.masterbot.application.channel.ChannelCapabilities;
import ru.yandex.masterbot.config.AppProperties;
import ru.yandex.masterbot.domain.ApplicationStatus;
import ru.yandex.masterbot.domain.channel.Channel;
import ru.yandex.masterbot.domain.channel.OutgoingMessage;
import ru.yandex.masterbot.domain.requester.Requester;
import ru.yandex.masterbot.port.MessengerCapabilities;
import ru.yandex.masterbot.port.NotificationOutbox;

class ApplicationNotificationListenerTest {
  private final FakeOutbox outbox = new FakeOutbox();
  private final ChannelCapabilities channels = mock(ChannelCapabilities.class);

  private ApplicationNotificationListener listener(String channel, String chat) {
    AppProperties properties = mock(AppProperties.class);
    when(properties.managersChat()).thenReturn(new AppProperties.ManagersChat(channel, chat));
    return new ApplicationNotificationListener(
        outbox, channels, new NotificationTemplates(), properties);
  }

  @Test
  void usesRecipientCapabilitiesAndRoleKeys() {
    MessengerCapabilities requesterCapabilities = mock(MessengerCapabilities.class);
    MessengerCapabilities managerCapabilities = mock(MessengerCapabilities.class);
    when(requesterCapabilities.maxTextLength()).thenReturn(4096);
    when(channels.capabilities(Channel.TELEGRAM)).thenReturn(requesterCapabilities);
    when(channels.capabilities(Channel.YANDEX360)).thenReturn(managerCapabilities);
    when(requesterCapabilities.escapeUserText(org.mockito.ArgumentMatchers.anyString()))
        .thenAnswer(invocation -> "requester-escaped:" + invocation.getArgument(0));
    when(managerCapabilities.escapeUserText(org.mockito.ArgumentMatchers.anyString()))
        .thenAnswer(invocation -> "[" + invocation.getArgument(0) + "]");
    ApplicationNotificationListener listener = listener("yandex360", "manager");
    UUID id = UUID.randomUUID();
    Requester requester = new Requester("telegram", "user", "chat", "Name");
    listener.onCreated(
        new ApplicationCreated(
            id, 1, "DIALOG", NotificationTestData.brief("😀".repeat(501)), requester));
    listener.onStatusChanged(
        new StatusChanged(id, 1, ApplicationStatus.IN_REVIEW, "<comment>", 1, requester));
    assertThat(outbox.messages)
        .extracting(OutgoingMessage::idempotencyKey)
        .containsExactly(
            "application:" + id + ":created:requester", "application:" + id + ":created:managers",
            "application:" + id + ":status:1:requester",
                "application:" + id + ":status:1:managers");
    assertThat(outbox.messages.get(1).text())
        .contains(
            "Источник: [DIALOG]",
            "Название: [CRM <project>]",
            "Заказчик: [Customer & Co]",
            "Заявитель: [Name]",
            "Описание: [" + "😀".repeat(500) + "]");
    assertThat(outbox.messages.get(2).text()).contains("requester-escaped");
    assertThat(outbox.messages.get(3).text()).doesNotContain("comment", "requester-escaped");
    assertThat(outbox.types)
        .containsExactly(
            "APPLICATION_CREATED",
            "APPLICATION_CREATED",
            "APPLICATION_STATUS_CHANGED",
            "APPLICATION_STATUS_CHANGED");
  }

  @Test
  void rejectsInvalidChannelWithAddressButSkipsLandingAndDisabledManagers() {
    ApplicationNotificationListener listener = listener("invalid", "");
    listener.onCreated(
        new ApplicationCreated(
            UUID.randomUUID(),
            1,
            "LANDING",
            NotificationTestData.brief(),
            new Requester("LANDING", null, null, "Customer")));
    assertThat(outbox.messages).isEmpty();
    assertThatThrownBy(() ->
            listener.onCreated(
                new ApplicationCreated(
                    UUID.randomUUID(),
                    1,
                    "LANDING",
                    NotificationTestData.brief(),
                    new Requester("LANDING", null, "chat", null))))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void keepsTwoRoleMessagesForSameAddress() {
    when(channels.capabilities(Channel.TELEGRAM))
        .thenReturn(new ru.yandex.masterbot.testing.FakeMessenger(Channel.TELEGRAM));
    listener("telegram", "chat")
        .onCreated(
            new ApplicationCreated(
                UUID.randomUUID(),
                1,
                "DIALOG",
                NotificationTestData.brief(),
                new Requester("telegram", "user", "chat", "Name")));
    assertThat(outbox.messages).hasSize(2);
    assertThat(outbox.messages.get(0).target()).isEqualTo(outbox.messages.get(1).target());
  }

  static class FakeOutbox implements NotificationOutbox {
    private final List<OutgoingMessage> messages = new ArrayList<>();
    private final List<String> types = new ArrayList<>();

    @Override
    public void enqueue(String type, OutgoingMessage message) {
      types.add(type);
      messages.add(message);
    }
  }
}
