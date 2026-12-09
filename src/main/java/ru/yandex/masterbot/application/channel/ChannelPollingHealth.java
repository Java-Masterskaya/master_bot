package ru.yandex.masterbot.application.channel;

import java.time.Instant;
import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.NonNull;
import org.springframework.stereotype.Component;
import ru.yandex.masterbot.domain.channel.Channel;

/**
 * Хранит текущее состояние polling для каждого канала.
 *
 * <p>Отслеживает состояние polling-потока, наличие распределённой блокировки, факт ожидания
 * блокировки, время последнего успешного опроса и последнюю ошибку.
 *
 * <p>Используется ChannelHealthIndicator для формирования health-статуса и предоставления
 * информации через Spring Boot Actuator.
 */
@Component
public class ChannelPollingHealth {

  /**
   * Состояния всех поддерживаемых каналов.
   *
   * <p>EnumMap эффективен для ключей-перечислений. Доступ к карте и её значениям осуществляется под
   * synchronized.
   */
  private final Map<Channel, ChannelStatus> statuses = new EnumMap<>(Channel.class);

  public ChannelPollingHealth() {
    // Создаём начальное состояние для каждого канала.
    for (Channel channel : Channel.values()) {
      statuses.put(channel, new ChannelStatus());
    }
  }

  /**
   * Фиксирует успешное получение распределённой блокировки.
   *
   * <p>Показывает, что текущий экземпляр приложения владеет блокировкой канала.
   */
  public synchronized void markLockAcquired(Channel channel) {
    ChannelStatus status = getStatus(channel);

    status.lockAcquired = true;
    status.waitingForLock = false;
  }

  /** Фиксирует освобождение распределённой блокировки. */
  public synchronized void markLockReleased(Channel channel) {
    ChannelStatus status = getStatus(channel);

    status.lockAcquired = false;
    status.waitingForLock = false;
  }

  /**
   * Фиксирует начало работы polling-потока.
   *
   * <p>Вызывается до попытки получения распределённой блокировки, поэтому running остаётся true
   * даже во время ожидания блокировки.
   */
  public synchronized void markPollingStarted(Channel channel) {
    ChannelStatus status = getStatus(channel);

    status.running = true;
    status.waitingForLock = false;
  }

  /**
   * Фиксирует ожидание освобождения распределённой блокировки.
   *
   * <p>Используется, когда блокировка уже удерживается другим экземпляром приложения.
   */
  public synchronized void markWaitingForLock(Channel channel) {
    ChannelStatus status = getStatus(channel);

    status.waitingForLock = true;
    status.lockAcquired = false;
  }

  /**
   * Фиксирует остановку polling-потока.
   *
   * <p>Состояние блокировки здесь не изменяется: её освобождение отдельно подтверждается методом
   * markLockReleased().
   */
  public synchronized void markPollingStopped(Channel channel) {
    ChannelStatus status = getStatus(channel);

    status.running = false;
    status.waitingForLock = false;
  }

  /**
   * Фиксирует успешный цикл опроса.
   *
   * <p>Обновляет время последнего успешного опроса и очищает информацию о предыдущей ошибке.
   */
  public synchronized void markPollSuccess(Channel channel) {
    ChannelStatus status = getStatus(channel);

    status.lastSuccessfulPoll = Instant.now();
    status.lastError = null;
    status.lastErrorAt = null;
  }

  /**
   * Фиксирует ошибку при опросе канала.
   *
   * <p>Время последнего успешного опроса не изменяется: оно продолжает показывать последний
   * действительно успешный цикл.
   */
  public synchronized void markPollFailure(Channel channel, Throwable error) {
    Objects.requireNonNull(error, "error");

    ChannelStatus status = getStatus(channel);
    status.waitingForLock = false;

    status.lastError =
        error.getMessage() != null ? error.getMessage() : error.getClass().getSimpleName();

    status.lastErrorAt = Instant.now();
  }

  /**
   * Возвращает неизменяемый снимок состояния всех каналов.
   *
   * <p>Снимок не зависит от дальнейших изменений внутренних объектов ChannelStatus. Его можно
   * безопасно использовать при формировании Actuator health-ответа.
   */
  public synchronized Map<Channel, ChannelSnapshot> snapshot() {
    Map<Channel, ChannelSnapshot> result = new EnumMap<>(Channel.class);

    statuses.forEach((channel, status) ->
        result.put(
            channel,
            new ChannelSnapshot(
                status.running,
                status.lockAcquired,
                status.waitingForLock,
                status.lastSuccessfulPoll,
                status.lastErrorAt,
                status.lastError)));

    return Map.copyOf(result);
  }

  /** Возвращает состояние конкретного канала. */
  public synchronized ChannelSnapshot snapshot(Channel channel) {
    ChannelStatus status = getStatus(channel);

    return new ChannelSnapshot(
        status.running,
        status.lockAcquired,
        status.waitingForLock,
        status.lastSuccessfulPoll,
        status.lastErrorAt,
        status.lastError);
  }

  /**
   * Получает внутреннее состояние канала.
   *
   * <p>Если канал не зарегистрирован, выбрасывает понятное исключение вместо возникновения
   * NullPointerException.
   */
  private @NonNull ChannelStatus getStatus(Channel channel) {
    Objects.requireNonNull(channel, "channel не должен быть null");

    ChannelStatus status = statuses.get(channel);

    if (status == null) {
      throw new IllegalArgumentException("Неизвестный канал: " + channel);
    }

    return status;
  }

  /**
   * Внутреннее изменяемое состояние канала.
   *
   * <p>Доступ к полям осуществляется только под synchronized-методами ChannelPollingHealth.
   */
  private static class ChannelStatus {

    /** Работает ли polling-поток текущего экземпляра приложения. */
    private boolean running;

    /** Удерживает ли текущий экземпляр распределённую блокировку канала. */
    private boolean lockAcquired;

    /** Ожидает ли текущий экземпляр освобождения распределённой блокировки. */
    private boolean waitingForLock;

    /** Время последнего успешного получения и обработки пачки событий. */
    private Instant lastSuccessfulPoll;

    /** Время последней ошибки polling. */
    private Instant lastErrorAt;

    /** Сообщение последней ошибки polling. */
    private String lastError;
  }

  /**
   * Неизменяемое представление состояния канала.
   *
   * <p>Используется для передачи данных в health indicator и другие компоненты.
   */
  public record ChannelSnapshot(
      boolean running,
      boolean lockAcquired,
      boolean waitingForLock,
      Instant lastSuccessfulPoll,
      Instant lastErrorAt,
      String lastError) {}
}
