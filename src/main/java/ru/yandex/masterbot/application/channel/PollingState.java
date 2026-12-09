package ru.yandex.masterbot.application.channel;

/**
 * Внутренние состояния polling-интеграции.
 *
 * <p>Эти состояния описывают именно механизм получения обновлений, а не общий статус приложения.
 */
public enum PollingState {

  /** Канал активно опрашивается текущим экземпляром. */
  ACTIVE,

  /** Polling работает, но экземпляр ожидает advisory lock. */
  STANDBY,

  /** Интеграция отключена в конфигурации. */
  DISABLED,

  /** Интеграция получает обновления через webhook. */
  WEBHOOK
}
