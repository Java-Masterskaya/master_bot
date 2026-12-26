package ru.yandex.masterbot.domain.channel;

import java.util.Locale;

/** Мессенджер, через который пользователь взаимодействует с ботом. */
public enum Channel {
  TELEGRAM,
  YANDEX360;

  /**
   * Находит канал по имени из настроек или хранилища без учёта регистра.
   *
   * @param name имя канала; TELEMOST — прежнее название YANDEX360
   * @return канал
   * @throws IllegalArgumentException если канал неизвестен
   */
  public static Channel fromName(String name) {
    String normalized = name.toUpperCase(Locale.ROOT);
    return normalized.equals("TELEMOST") ? YANDEX360 : valueOf(normalized);
  }
}
