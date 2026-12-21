package ru.yandex.masterbot.application.notification;

import java.util.List;
import java.util.Locale;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import ru.yandex.masterbot.application.application.ApplicationCreated;
import ru.yandex.masterbot.application.application.StatusChanged;
import ru.yandex.masterbot.application.channel.ChannelCapabilities;
import ru.yandex.masterbot.config.AppProperties;
import ru.yandex.masterbot.domain.channel.Channel;
import ru.yandex.masterbot.domain.channel.OutgoingMessage;
import ru.yandex.masterbot.domain.channel.Target;
import ru.yandex.masterbot.domain.requester.Requester;
import ru.yandex.masterbot.port.NotificationOutbox;

/** Записывает уведомления перед commit бизнес-транзакции. */
@Component
public class ApplicationNotificationListener {
  private final NotificationOutbox outbox;
  private final ChannelCapabilities channels;
  private final NotificationTemplates templates;
  private final AppProperties.ManagersChat managers;

  public ApplicationNotificationListener(
      NotificationOutbox outbox,
      ChannelCapabilities channels,
      NotificationTemplates templates,
      AppProperties properties) {
    this.outbox = outbox;
    this.channels = channels;
    this.templates = templates;
    this.managers = properties.managersChat();
  }

  @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
  public void onCreated(ApplicationCreated event) {
    Target requester = requesterTarget(event.requester());
    String prefix = "application:" + event.id() + ":created:";
    if (requester != null) {
      channels.capabilities(requester.channel());
      enqueue(
          "APPLICATION_CREATED",
          requester,
          templates.formatRequesterConfirmation(event),
          prefix + "requester");
    }
    Target target = target(managers.channel(), managers.chatId());
    if (target != null) {
      enqueue(
          "APPLICATION_CREATED",
          target,
          templates.formatManagersCard(event, channels.capabilities(target.channel())),
          prefix + "managers");
    }
  }

  @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
  public void onStatusChanged(StatusChanged event) {
    Target requester = requesterTarget(event.requester());
    String prefix = "application:" + event.id() + ":status:" + event.version() + ":";
    if (requester != null) {
      enqueue(
          "APPLICATION_STATUS_CHANGED",
          requester,
          templates.formatRequesterStatus(event, channels.capabilities(requester.channel())),
          prefix + "requester");
    }
    Target target = target(managers.channel(), managers.chatId());
    if (target != null) {
      channels.capabilities(target.channel());
      enqueue(
          "APPLICATION_STATUS_CHANGED",
          target,
          templates.formatManagersStatus(event),
          prefix + "managers");
    }
  }

  private Target requesterTarget(Requester requester) {
    return requester == null ? null : target(requester.channel(), requester.chatId());
  }

  private Target target(String channel, String chatId) {
    if (chatId == null || chatId.isBlank()) {
      return null;
    }
    if (channel == null || channel.isBlank()) {
      throw new IllegalArgumentException("Notification channel is required for a nonempty address");
    }
    String name = channel.toUpperCase(Locale.ROOT);
    // В Requester может быть указан TELEMOST, а в реестре канал называется YANDEX360
    if (name.equals("TELEMOST")) {
      name = Channel.YANDEX360.name();
    }
    return new Target(Channel.valueOf(name), chatId);
  }

  private void enqueue(String type, Target target, String text, String key) {
    outbox.enqueue(type, new OutgoingMessage(target, text, List.of(), key));
  }
}
