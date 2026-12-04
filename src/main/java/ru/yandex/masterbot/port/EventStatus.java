package ru.yandex.masterbot.port;

/** Статус события в Inbox. Терминальные — PROCESSED и FAILED. */
public enum EventStatus {
  RECEIVED, // зафиксировано, но ещё не обрабатывалось
  PROCESSING, // обрабатывается прямо сейчас или «осиротело» после сбоя
  PROCESSED, // успешно обработано — терминальный
  FAILED; // исчерпал попытки, ждёт ручного решения — терминальный

  public boolean isTerminal() {
    return this == PROCESSED || this == FAILED;
  }
}
