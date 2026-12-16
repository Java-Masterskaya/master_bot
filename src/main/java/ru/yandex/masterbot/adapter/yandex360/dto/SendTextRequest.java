package ru.yandex.masterbot.adapter.yandex360.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

/** DTO запроса на отправку сообщения в Яндекс 360. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record SendTextRequest(
    @JsonProperty("chat_id") String chatId,
    String text,
    @JsonProperty("payload_id") String payloadId,
    @JsonProperty("suggest_buttons") SuggestButtons suggestButtons) {

  /** Совместимость с простым текстовым запросом. */
  public SendTextRequest(String chatId, String text) {
    this(chatId, text, null, null);
  }
}
