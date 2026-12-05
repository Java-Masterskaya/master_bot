package ru.yandex.masterbot.application.dialog;

import org.jspecify.annotations.NonNull;
import ru.yandex.masterbot.domain.channel.IncomingEvent;

/**
 * Сервис обработки входящих событий от каналов мессенджеров.
 *
 * <p>Принимает нормализованные события от polling-адаптеров и передаёт их в соответствующую
 * бизнес-логику диалогов.
 *
 * <p>Обработка события должна быть идемпотентной: повторная доставка одного события не должна
 * приводить к повторному выполнению бизнес-операций.
 *
 * <p>Транзакционные границы обработки определяются реализацией сервиса и компонентами
 * application-слоя.
 */
public interface DialogService {

  /**
   * Обрабатывает входящее событие.
   *
   * @param event нормализованное входящее событие, не null
   */
  void onEvent(@NonNull IncomingEvent event);
}
