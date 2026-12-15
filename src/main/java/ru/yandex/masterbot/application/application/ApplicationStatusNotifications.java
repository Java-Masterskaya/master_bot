package ru.yandex.masterbot.application.application;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.springframework.stereotype.Service;
import ru.yandex.masterbot.application.outbox.OutboxWriter;
import ru.yandex.masterbot.config.AppProperties;
import ru.yandex.masterbot.domain.Application;
import ru.yandex.masterbot.domain.channel.Channel;
import ru.yandex.masterbot.domain.channel.OutgoingMessage;
import ru.yandex.masterbot.domain.channel.Target;
import ru.yandex.masterbot.domain.requester.Requester;

/** Ставит уведомления о смене статуса в очередь текущей транзакции. */
@Service
public class ApplicationStatusNotifications {

  private static final String EVENT_TYPE = "APPLICATION_STATUS_CHANGED";

  private final OutboxWriter outbox;
  private final AppProperties.ManagersChat managers;

  public ApplicationStatusNotifications(OutboxWriter outbox, AppProperties properties) {
    this.outbox = outbox;
    this.managers = properties.managersChat();
  }

  public void enqueue(Application application, Requester requester) {
    Set<Target> targets = new LinkedHashSet<>();
    if (requester != null) {
      addTarget(targets, requester.channel(), requester.chatId());
    }
    addTarget(targets, managers.channel(), managers.chatId());

    String message =
        "Статус заявки №%d изменён на %s.".formatted(application.number(), application.status());
    int recipient = 0;
    for (Target target : targets) {
      String key =
          "application:%s:status:%d:%d"
              .formatted(application.id(), application.version(), recipient++);
      outbox.enqueue(EVENT_TYPE, new OutgoingMessage(target, message, List.of(), key));
    }
  }

  private static void addTarget(Set<Target> targets, String channel, String chatId) {
    if (channel == null || chatId == null || chatId.isBlank()) {
      return;
    }
    String name = channel.toUpperCase(Locale.ROOT);
    if (name.equals("TELEMOST")) {
      name = Channel.YANDEX360.name();
    }
    for (Channel candidate : Channel.values()) {
      if (candidate.name().equals(name)) {
        targets.add(new Target(candidate, chatId));
        return;
      }
    }
  }
}
