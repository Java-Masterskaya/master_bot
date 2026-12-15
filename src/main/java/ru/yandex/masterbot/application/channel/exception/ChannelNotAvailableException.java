package ru.yandex.masterbot.application.channel.exception;

public class ChannelNotAvailableException extends RuntimeException {

  public ChannelNotAvailableException(String message) {
    super(message);
  }
}
