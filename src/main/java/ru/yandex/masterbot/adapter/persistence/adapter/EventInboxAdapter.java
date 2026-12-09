package ru.yandex.masterbot.adapter.persistence.adapter;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NonNull;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import ru.yandex.masterbot.adapter.persistence.entity.ChannelInboxEntity;
import ru.yandex.masterbot.adapter.persistence.entity.embeddable.ChannelInboxId;
import ru.yandex.masterbot.adapter.persistence.repository.ChannelInboxJpaRepository;
import ru.yandex.masterbot.domain.channel.Channel;
import ru.yandex.masterbot.domain.channel.IncomingEvent;
import ru.yandex.masterbot.port.EventInbox;
import ru.yandex.masterbot.port.EventStatus;

/**
 * Persistence-адаптер для журнала входящих событий.
 *
 * <p>Реализует порт EventInbox через Spring Data JPA.
 *
 * <p>Отвечает за:
 *
 * <ul>
 *   <li>регистрацию входящих событий с защитой от дубликатов;
 *   <li>получение текущего статуса события;
 *   <li>блокировку записи на время обработки;
 *   <li>фиксацию успешной обработки.
 * </ul>
 *
 * <p>Уникальность события обеспечивается составным ключом (channel, update_id) в таблице
 * channel_inbox.
 */
@Repository
@RequiredArgsConstructor
public class EventInboxAdapter implements EventInbox {

  private final ChannelInboxJpaRepository repository;
  private final ObjectMapper objectMapper;

  /**
   * Регистрирует событие, если оно ещё не было зарегистрировано.
   *
   * <p>Повторная регистрация не изменяет существующую запись.
   *
   * <p>Операция обязательно выполняется внутри транзакции обработки события. При ошибке
   * бизнес-обработки регистрация также откатится.
   */
  @Override
  @Transactional(propagation = Propagation.MANDATORY)
  public void register(@NonNull IncomingEvent event) {
    try {
      repository.insertIfAbsent(
          event.channel().name(), event.updateId(), objectMapper.writeValueAsString(event));
    } catch (JsonProcessingException exception) {
      throw new IllegalStateException(
          "Не удалось сериализовать входящее событие: " + event.updateId(), exception);
    }
  }

  /**
   * Возвращает статус события из Inbox.
   *
   * <p>Если запись отсутствует, возвращает null.
   *
   * <p>Метод предназначен для чтения статуса вне процесса обработки. Для проверки перед обработкой
   * следует использовать statusOfForUpdate().
   */
  @Override
  @Transactional(readOnly = true)
  public EventStatus statusOf(@NonNull Channel channel, @NonNull String updateId) {

    ChannelInboxId id = new ChannelInboxId(channel.name(), updateId);

    return repository.findById(id).map(ChannelInboxEntity::getStatus).orElse(null);
  }

  /**
   * Возвращает статус события с блокировкой записи до завершения транзакции.
   *
   * <p>Блокировка предотвращает одновременную обработку одного события несколькими потоками или
   * экземплярами приложения.
   *
   * <p>Перед вызовом запись должна быть зарегистрирована через register().
   */
  @Override
  @Transactional(propagation = Propagation.MANDATORY)
  public @NonNull EventStatus statusOfForUpdate(
      @NonNull Channel channel, @NonNull String updateId) {

    ChannelInboxId id = new ChannelInboxId(channel.name(), updateId);

    return repository
        .findByIdForUpdate(id)
        .map(ChannelInboxEntity::getStatus)
        .orElseThrow(() ->
            new IllegalStateException(
                "Событие отсутствует в Inbox: channel=%s, updateId=%s"
                    .formatted(channel, updateId)));
  }

  /**
   * Фиксирует успешную обработку события.
   *
   * <p>Статус изменяется на PROCESSED, также фиксируется время обработки. Повторный вызов для уже
   * терминального события не изменяет его статус.
   *
   * <p>Операция выполняется в той же транзакции, что и бизнес-обработка.
   */
  @Override
  @Transactional(propagation = Propagation.MANDATORY)
  public void markProcessed(@NonNull Channel channel, @NonNull String updateId) {

    ChannelInboxId id = new ChannelInboxId(channel.name(), updateId);

    ChannelInboxEntity entity =
        repository
            .findByIdForUpdate(id)
            .orElseThrow(() ->
                new IllegalStateException(
                    "Невозможно отметить необработанное событие: "
                        + "channel=%s, updateId=%s".formatted(channel, updateId)));

    EventStatus currentStatus = entity.getStatus();

    // Не изменяем терминальные статусы и не перезаписываем время
    // уже успешно обработанного события.
    if (currentStatus.isTerminal()) {
      return;
    }

    // Обрабатывать можно только зарегистрированные, но ещё
    // не завершённые события.
    if (currentStatus != EventStatus.RECEIVED && currentStatus != EventStatus.PROCESSING) {
      throw new IllegalStateException(
          "Недопустимый статус события для завершения: "
              + "channel=%s, updateId=%s, status=%s".formatted(channel, updateId, currentStatus));
    }

    entity.setStatus(EventStatus.PROCESSED);
    entity.setProcessedAt(Instant.now());
  }
}
