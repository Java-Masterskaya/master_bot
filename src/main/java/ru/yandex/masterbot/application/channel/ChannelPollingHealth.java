package ru.yandex.masterbot.application.channel;

import java.time.Instant;
import java.util.EnumMap;
import java.util.Map;
import org.springframework.stereotype.Component;
import ru.yandex.masterbot.domain.channel.Channel;

/**
 * Хранит текущее состояние polling для каждого канала.
 *
 * <p>Используется ChannelHealthIndicator для формирования health-статуса.
 */
@Component
public class ChannelPollingHealth {

  private final Map<Channel, ChannelStatus> statuses = new EnumMap<>(Channel.class);

  public ChannelPollingHealth() {
    for (Channel channel : Channel.values()) {
      statuses.put(channel, new ChannelStatus());
    }
  }

  public synchronized void markLockAcquired(Channel channel) {
    ChannelStatus status = statuses.get(channel);
    status.lockAcquired = true;
  }

  public synchronized void markLockReleased(Channel channel) {
    ChannelStatus status = statuses.get(channel);
    status.lockAcquired = false;
  }

  public synchronized void markPollingStarted(Channel channel) {
    ChannelStatus status = statuses.get(channel);
    status.running = true;
  }

  public synchronized void markPollingStopped(Channel channel) {
    ChannelStatus status = statuses.get(channel);
    status.running = false;
    status.lockAcquired = false;
  }

  public synchronized void markPollSuccess(Channel channel) {
    ChannelStatus status = statuses.get(channel);
    status.lastSuccessfulPoll = Instant.now();
    status.lastError = null;
    status.lastErrorAt = null;
  }

  public synchronized void markPollFailure(Channel channel, Throwable error) {
    ChannelStatus status = statuses.get(channel);
    status.lastError = error.getMessage();
    status.lastErrorAt = Instant.now();
  }

  public synchronized Map<Channel, ChannelSnapshot> snapshot() {
    Map<Channel, ChannelSnapshot> result = new EnumMap<>(Channel.class);

    statuses.forEach((channel, status) ->
        result.put(
            channel,
            new ChannelSnapshot(
                status.running,
                status.lockAcquired,
                status.lastSuccessfulPoll,
                status.lastErrorAt,
                status.lastError)));

    return Map.copyOf(result);
  }

  private static class ChannelStatus {
    private boolean running;
    private boolean lockAcquired;
    private Instant lastSuccessfulPoll;
    private Instant lastErrorAt;
    private String lastError;
  }

  public record ChannelSnapshot(
      boolean running,
      boolean lockAcquired,
      Instant lastSuccessfulPoll,
      Instant lastErrorAt,
      String lastError) {}
}
