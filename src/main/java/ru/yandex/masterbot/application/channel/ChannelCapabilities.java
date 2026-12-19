package ru.yandex.masterbot.application.channel;

import java.util.Map;
import java.util.Objects;
import ru.yandex.masterbot.domain.channel.Channel;
import ru.yandex.masterbot.port.MessengerCapabilities;

/** Возможности подготовки сообщений, доступные независимо от состояния транспорта. */
public class ChannelCapabilities {
  private final Map<Channel, MessengerCapabilities> capabilities;

  public ChannelCapabilities(Map<Channel, MessengerCapabilities> capabilities) {
    this.capabilities = Map.copyOf(capabilities);
  }

  public MessengerCapabilities capabilities(Channel channel) {
    MessengerCapabilities result = capabilities.get(Objects.requireNonNull(channel));
    if (result == null) {
      throw new IllegalArgumentException("Capabilities are not configured for " + channel);
    }
    return result;
  }
}
