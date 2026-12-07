package ru.yandex.masterbot.application.dialog;

public interface InboxStore {
  boolean tryInsert(String channel, String updateId, String payloadJson);
}
