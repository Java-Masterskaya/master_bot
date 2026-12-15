package ru.yandex.masterbot.config;

public class PayloadTooLargeException extends RuntimeException {
  public PayloadTooLargeException(long maxBytes) {
    super("Request body exceeds " + maxBytes + " bytes");
  }
}
