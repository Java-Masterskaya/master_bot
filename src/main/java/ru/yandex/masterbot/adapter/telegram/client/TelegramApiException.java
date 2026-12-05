package ru.yandex.masterbot.adapter.telegram.client;

/** Безопасные сведения об отказе Bot API без URL, токена и исходного HTTP-исключения. */
public class TelegramApiException extends RuntimeException {
  private final Kind kind;
  private final Integer httpStatus;
  private final Integer errorCode;
  private final Integer retryAfter;

  public TelegramApiException(
      Kind kind, Integer httpStatus, Integer errorCode, String description, Integer retryAfter) {
    super(description);
    this.kind = kind;
    this.httpStatus = httpStatus;
    this.errorCode = errorCode;
    this.retryAfter = retryAfter;
  }

  public Kind getKind() {
    return kind;
  }

  public Integer getHttpStatus() {
    return httpStatus;
  }

  public Integer getErrorCode() {
    return errorCode;
  }

  /** Возвращает рекомендованное API ожидание в секундах либо null. */
  public Integer getRetryAfter() {
    return retryAfter;
  }

  public enum Kind {
    API,
    TRANSPORT,
    INVALID_RESPONSE
  }
}
