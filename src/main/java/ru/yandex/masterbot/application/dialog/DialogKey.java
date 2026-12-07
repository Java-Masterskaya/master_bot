package ru.yandex.masterbot.application.dialog;

import java.util.Objects;
import ru.yandex.masterbot.domain.channel.Channel;

/** Идентификатор черновика пользователя в конкретном мессенджере. */
public record DialogKey(Channel channel, String userId) {

  public DialogKey {
    Objects.requireNonNull(channel, "канал не должен быть null");
    Objects.requireNonNull(userId, "идентификатор пользователя не должен быть null");

    if (userId.isBlank() || "unknown".equals(userId)) {
      throw new IllegalArgumentException("нужен известный идентификатор пользователя");
    }
  }
}
