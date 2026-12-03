package ru.yandex.masterbot.adapter.telegram.inbound;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ru.yandex.masterbot.adapter.telegram.client.TelegramApiException;
import ru.yandex.masterbot.adapter.telegram.client.TelegramClient;
import ru.yandex.masterbot.adapter.telegram.client.dto.TelegramCallbackQuery;
import ru.yandex.masterbot.adapter.telegram.client.dto.TelegramMessage;
import ru.yandex.masterbot.adapter.telegram.client.dto.TelegramUpdate;
import ru.yandex.masterbot.adapter.telegram.client.dto.TelegramUser;
import ru.yandex.masterbot.domain.channel.Channel;
import ru.yandex.masterbot.domain.channel.ChannelUserRef;
import ru.yandex.masterbot.domain.channel.IncomingEvent;
import ru.yandex.masterbot.domain.channel.Target;
import ru.yandex.masterbot.port.ButtonPayloadStore;

/** Обрабатывает обновление для polling и webhook: подтверждает callback и читает данные кнопки. */
public class TelegramUpdateProcessor {
  private static final Logger log = LoggerFactory.getLogger(TelegramUpdateProcessor.class);
  private static final Pattern TOKEN_PATTERN =
      Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");
  private final TelegramClient client;
  private final ButtonPayloadStore payloadStore;

  public TelegramUpdateProcessor(TelegramClient client, ButtonPayloadStore payloadStore) {
    this.client = client;
    this.payloadStore = payloadStore;
  }

  /** Преобразует обновление в событие ядра; ошибки хранилища не подавляет. */
  public Optional<IncomingEvent> process(TelegramUpdate update) {
    String updateId = Long.toString(update.updateId());
    if (update.callbackQuery() != null) {
      return processCallback(updateId, update.callbackQuery());
    }
    TelegramMessage message = update.message();
    if (!isPrivate(message) || message.from() == null) {
      return Optional.empty();
    }
    ChannelUserRef from = createUserRef(message.from(), message);
    if (message.text() != null) {
      return Optional.of(processText(updateId, from, message.text()));
    }
    return Optional.of(
        new IncomingEvent.Unsupported(
            Channel.TELEGRAM, updateId, from, resolveUnsupportedKind(message)));
  }

  private IncomingEvent processText(String updateId, ChannelUserRef from, String text) {
    if (!text.startsWith("/")) {
      return new IncomingEvent.Text(Channel.TELEGRAM, updateId, from, text);
    }
    String[] words = text.substring(1).strip().split("\\s+");
    String name = words[0].split("@", 2)[0];
    if (!name.isEmpty()) {
      List<String> args = Arrays.asList(words).subList(1, words.length);
      return new IncomingEvent.Command(Channel.TELEGRAM, updateId, from, name, args);
    }
    return new IncomingEvent.Unsupported(Channel.TELEGRAM, updateId, from, "command");
  }

  private String resolveUnsupportedKind(TelegramMessage message) {
    if (message.document() != null) {
      return "document";
    }
    if (message.sticker() != null) {
      return "sticker";
    }
    if (message.photo() != null) {
      return "photo";
    }
    return "message";
  }

  private Optional<IncomingEvent> processCallback(String updateId, TelegramCallbackQuery callback) {
    if (callback.id() != null && !callback.id().isBlank()) {
      try {
        client.answerCallbackQuery(callback.id());
      } catch (TelegramApiException exception) {
        // Подтверждение влияет на индикатор Telegram, но не отменяет действие пользователя.
        log.warn(
            "Не удалось подтвердить callback Telegram: kind={}, status={}, code={}",
            exception.getKind(),
            exception.getHttpStatus(),
            exception.getErrorCode());
      }
    }
    if (!isPrivate(callback.message()) || callback.from() == null || callback.data() == null) {
      return Optional.empty();
    }
    if (!TOKEN_PATTERN.matcher(callback.data()).matches()) {
      return Optional.empty();
    }
    Target target = new Target(Channel.TELEGRAM, Long.toString(callback.message().chat().id()));
    return payloadStore
        .find(target, callback.data())
        .map(stored ->
            new IncomingEvent.ButtonPress(
                Channel.TELEGRAM,
                updateId,
                createUserRef(callback.from(), callback.message()),
                stored.actionId(),
                stored.payload()));
  }

  private static boolean isPrivate(TelegramMessage message) {
    return message != null && message.chat() != null && "private".equals(message.chat().type());
  }

  private static ChannelUserRef createUserRef(TelegramUser user, TelegramMessage message) {
    String name = user.firstName() == null ? "" : user.firstName();
    if (user.lastName() != null && !user.lastName().isBlank()) {
      name = (name + " " + user.lastName()).strip();
    }
    return new ChannelUserRef(
        Channel.TELEGRAM, Long.toString(user.id()), Long.toString(message.chat().id()), name);
  }
}
