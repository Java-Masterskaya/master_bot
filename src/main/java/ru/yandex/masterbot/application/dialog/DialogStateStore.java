package ru.yandex.masterbot.application.dialog;

import java.util.Optional;
import org.jspecify.annotations.NonNull;
import ru.yandex.masterbot.domain.dialog.DialogState;

/** Хранилище состояний диалогов пользователей. */
public interface DialogStateStore {

  /**
   * Возвращает сохранённое состояние пользователя.
   *
   * @param key канал и идентификатор пользователя
   * @return состояние диалога или Optional.empty(), если оно отсутствует
   */
  @NonNull Optional<DialogState> find(@NonNull DialogKey key);

  /**
   * Сохраняет новое или обновлённое состояние пользователя.
   *
   * @param key владелец черновика
   * @param state состояние диалога
   */
  void save(@NonNull DialogKey key, @NonNull DialogState state);

  /**
   * Удаляет состояние пользователя. Отсутствие записи не является ошибкой.
   *
   * @param key владелец черновика
   */
  void delete(@NonNull DialogKey key);
}
