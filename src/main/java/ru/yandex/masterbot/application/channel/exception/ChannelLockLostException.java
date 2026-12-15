package ru.yandex.masterbot.application.channel.exception;

import org.jspecify.annotations.NonNull;

/** Сигнализирует о потере распределённой блокировки или невозможности подтвердить её владение. */
public class ChannelLockLostException extends RuntimeException {

  public ChannelLockLostException(@NonNull String message, Throwable cause) {
    super(message, cause);
  }

  public ChannelLockLostException(@NonNull String message) {
    super(message);
  }
}
