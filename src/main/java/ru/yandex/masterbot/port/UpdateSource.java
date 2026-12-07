package ru.yandex.masterbot.port;

import java.util.List;
import java.util.Objects;
import ru.yandex.masterbot.domain.channel.Channel;
import ru.yandex.masterbot.domain.channel.IncomingEvent;

/**
 * Единый источник событий для polling-адаптеров мессенджеров.
 *
 * <p>Адаптер получает обновления и преобразует их в IncomingEvent. Курсор возвращается вызывающей
 * стороне и не сохраняется внутри адаптера.
 */
public interface UpdateSource {

  /** Возвращает канал, к которому относится источник событий. */
  Channel channel();

  /**
   * Получает события после указанного курсора.
   *
   * <p>Пустая строка означает первый запрос. Курсор является непрозрачной строкой: его формат
   * определяется API конкретного канала.
   *
   * @param cursor последний сохранённый курсор, не null
   * @return события и курсор следующей пачки
   */
  Batch fetch(String cursor);

  /**
   * Результат одного запроса к источнику событий.
   *
   * <p>nextCursor сохраняется polling-циклом только после успешной обработки всех событий пачки.
   */
  record Batch(List<IncomingEvent> events, String nextCursor) {

    public Batch {
      events = List.copyOf(Objects.requireNonNull(events, "список событий не должен быть null"));

      Objects.requireNonNull(nextCursor, "следующий курсор не должен быть null");
    }
  }
}
