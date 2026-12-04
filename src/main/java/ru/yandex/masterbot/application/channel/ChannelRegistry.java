package ru.yandex.masterbot.application.channel;

import java.util.Collection;
import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Component;
import ru.yandex.masterbot.domain.channel.Channel;
import ru.yandex.masterbot.port.UpdateSource;

@Component
public class ChannelRegistry {

  private final Map<Channel, UpdateSource> sources;

  public ChannelRegistry(Collection<UpdateSource> updateSources) {
    Map<Channel, UpdateSource> registry = new EnumMap<>(Channel.class);

    for (UpdateSource source : updateSources) {
      Channel channel = source.channel();

      if (registry.putIfAbsent(channel, source) != null) {
        throw new IllegalStateException(
            "Для канала %s зарегистрировано несколько UpdateSource".formatted(channel));
      }
    }

    this.sources = Collections.unmodifiableMap(registry);
  }

  public Optional<UpdateSource> find(Channel channel) {
    return Optional.ofNullable(sources.get(channel));
  }

  public UpdateSource getRequired(Channel channel) {
    UpdateSource source = sources.get(channel);

    if (source == null) {
      throw new IllegalArgumentException("Канал %s не зарегистрирован".formatted(channel));
    }

    return source;
  }

  public Collection<UpdateSource> getAll() {
    return sources.values();
  }

  public boolean contains(Channel channel) {
    return sources.containsKey(channel);
  }
}
