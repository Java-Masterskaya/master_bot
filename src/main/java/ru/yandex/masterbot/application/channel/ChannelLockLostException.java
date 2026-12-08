package ru.yandex.masterbot.application.channel;

import org.jspecify.annotations.NonNull;

public class ChannelLockLostException extends RuntimeException {

  public ChannelLockLostException(@NonNull String message, Throwable cause) {
    super(message, cause);
  }

  public ChannelLockLostException(@NonNull String message) {
    super(message);
  }
}
