package ru.yandex.masterbot.port;

import java.time.Instant;
import java.util.Optional;
import ru.yandex.masterbot.domain.channel.Target;

/** Хранилище данных кнопок для адаптеров мессенджеров. */
public interface ButtonPayloadStore {

  /**
   * Сохраняет данные для адресата и возвращает UUID в каноническом строковом представлении в нижнем
   * регистре. Запись фиксируется независимо от внешней транзакции.
   */
  String save(Target target, String actionId, String payload);

  /**
   * Ищет данные по каналу, чату и токену без удаления записи. Токен — канонический UUID в нижнем
   * регистре. Ошибка чтения не считается отсутствием токена.
   */
  Optional<StoredButtonPayload> find(Target target, String token);

  /** Удаляет записи, созданные строго раньше порога, и возвращает их количество. */
  int deleteOlderThan(Instant threshold);

  record StoredButtonPayload(String actionId, String payload) {
    @Override
    public String toString() {
      return "StoredButtonPayload[***]";
    }
  }
}
