package ru.yandex.masterbot.domain.dialog;

/** Этап жизненного цикла диалога заполнения брифа. */
public enum DialogPhase {
  ASKING,
  REVIEW,
  SELECTING_FIELD,
  EDITING,
  SUBMITTED,
  CANCELLED
}
