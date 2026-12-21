package ru.yandex.masterbot.application.admin;

/** Некорректные параметры запроса списка заявок или курсор. */
public class InvalidApplicationListRequestException extends RuntimeException {

  public InvalidApplicationListRequestException(String message) {
    super(message);
  }

  public InvalidApplicationListRequestException(String message, Throwable cause) {
    super(message, cause);
  }
}
