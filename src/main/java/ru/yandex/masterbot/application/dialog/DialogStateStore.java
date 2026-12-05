package ru.yandex.masterbot.application.dialog;

import java.util.Optional;
import org.jspecify.annotations.NonNull;
import ru.yandex.masterbot.domain.channel.Target;
import ru.yandex.masterbot.domain.dialog.DialogState;

/**
 * Хранилище состояний диалогов пользователей.
 *
 * <p>Для каждой цели диалога (канал и идентификатор чата) хранится одно актуальное состояние.
 *
 * <p>Хранилище позволяет восстановить диалог после перезапуска приложения и продолжить обработку с
 * последнего сохранённого состояния.
 *
 * <p>Реализация должна обеспечивать потокобезопасность операций, поскольку события одного или
 * нескольких диалогов могут обрабатываться параллельно.
 */
public interface DialogStateStore {

  /**
   * Возвращает сохранённое состояние диалога.
   *
   * @param target идентификатор цели диалога, не null
   * @return состояние диалога или Optional.empty(), если оно отсутствует
   */
  @NonNull Optional<DialogState> find(@NonNull Target target);

  /**
   * Сохраняет новое состояние диалога.
   *
   * <p>Если состояние для указанной цели уже существует, оно должно быть обновлено.
   *
   * @param state состояние диалога, не null
   */
  void save(@NonNull DialogState state);

  /**
   * Удаляет состояние диалога.
   *
   * <p>Если состояние отсутствует, операция завершается без ошибки.
   *
   * @param target идентификатор цели диалога, не null
   */
  void delete(@NonNull Target target);
}
