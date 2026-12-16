package ru.yandex.masterbot.adapter.yandex360.outbound;

import java.util.List;
import java.util.Objects;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import ru.yandex.masterbot.adapter.yandex360.client.YandexClient;
import ru.yandex.masterbot.adapter.yandex360.dto.SendTextRequest;
import ru.yandex.masterbot.adapter.yandex360.dto.SuggestButtons;
import ru.yandex.masterbot.adapter.yandex360.dto.YandexServerActionDirective;
import ru.yandex.masterbot.adapter.yandex360.dto.YandexSuggestButton;
import ru.yandex.masterbot.domain.channel.Button;
import ru.yandex.masterbot.domain.channel.Channel;
import ru.yandex.masterbot.domain.channel.OutgoingMessage;
import ru.yandex.masterbot.port.MessengerSendException;
import ru.yandex.masterbot.port.MessengerSender;

/** Отправляет сообщения и кнопки через API Яндекс 360. */
@Component("yandexMessengerSender")
@ConditionalOnProperty(prefix = "app.channels.yandex360", name = "enabled", havingValue = "true")
public class YandexMessengerSender implements MessengerSender {

  private static final String SERVER_ACTION = "server_action";
  private static final String BUTTON_LAYOUT = "true";

  private final YandexClient client;

  public YandexMessengerSender(YandexClient client) {
    this.client = Objects.requireNonNull(client);
  }

  @Override
  public void send(OutgoingMessage message) throws MessengerSendException {
    Objects.requireNonNull(message, "сообщение не должно быть null");

    if (message.target().channel() != Channel.YANDEX360) {
      throw new IllegalArgumentException("Yandex sender поддерживает только канал YANDEX360");
    }

    SendTextRequest request = map(message);

    try {
      client.sendText(request);
    } catch (RuntimeException exception) {
      throw new MessengerSendException(
          "Не удалось отправить сообщение через Яндекс 360", exception);
    }
  }

  private SendTextRequest map(OutgoingMessage message) {
    SuggestButtons suggestButtons =
        message.buttons().isEmpty()
            ? null
            : new SuggestButtons(BUTTON_LAYOUT, mapRows(message.buttons()));

    return new SendTextRequest(
        message.target().chatId(), message.text(), message.idempotencyKey(), suggestButtons);
  }

  private List<List<YandexSuggestButton>> mapRows(List<List<Button>> rows) {
    return rows.stream().map(row -> row.stream().map(this::mapButton).toList()).toList();
  }

  private YandexSuggestButton mapButton(Button button) {
    YandexServerActionDirective directive =
        new YandexServerActionDirective(SERVER_ACTION, button.actionId(), button.payload());

    return new YandexSuggestButton(button.title(), List.of(directive));
  }
}
