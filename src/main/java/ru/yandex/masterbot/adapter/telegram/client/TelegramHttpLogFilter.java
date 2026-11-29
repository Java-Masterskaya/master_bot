package ru.yandex.masterbot.adapter.telegram.client;

import java.util.logging.Filter;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.regex.Pattern;

/** Маскирует токен в JUL-логах, включаемых через jdk.httpclient.HttpClient.log. */
final class TelegramHttpLogFilter implements Filter {
  // Сильная ссылка сохраняет logger и его фильтр между вызовами клиентов.
  private static final Logger HTTP_LOGGER = Logger.getLogger("jdk.httpclient.HttpClient");
  private static final Pattern BOT_PATH = Pattern.compile("/bot[^/\\s]+/");
  private final Filter previous;

  private TelegramHttpLogFilter(Filter previous) {
    this.previous = previous;
  }

  static synchronized void install() {
    if (!(HTTP_LOGGER.getFilter() instanceof TelegramHttpLogFilter)) {
      HTTP_LOGGER.setFilter(new TelegramHttpLogFilter(HTTP_LOGGER.getFilter()));
    }
  }

  @Override
  public boolean isLoggable(LogRecord record) {
    if (record.getMessage() != null) {
      record.setMessage(redact(record.getMessage()));
    }
    Object[] parameters = record.getParameters();
    if (parameters != null) {
      Object[] sanitized = parameters.clone();
      for (int index = 0; index < sanitized.length; index++) {
        if (sanitized[index] != null) {
          String value = sanitized[index].toString();
          if (BOT_PATH.matcher(value).find()) {
            sanitized[index] = redact(value);
          }
        }
      }
      record.setParameters(sanitized);
    }
    return previous == null || previous.isLoggable(record);
  }

  private String redact(String value) {
    return BOT_PATH.matcher(value).replaceAll("/bot***/");
  }
}
