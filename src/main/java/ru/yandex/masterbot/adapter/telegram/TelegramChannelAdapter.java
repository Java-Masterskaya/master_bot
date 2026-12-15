package ru.yandex.masterbot.adapter.telegram;

import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import ru.yandex.masterbot.domain.channel.Channel;
import ru.yandex.masterbot.port.ChannelAdapter;
import ru.yandex.masterbot.port.MessengerCapabilities;
import ru.yandex.masterbot.port.MessengerSender;
import ru.yandex.masterbot.port.SendErrorClassifier;
import ru.yandex.masterbot.port.UpdateSource;

@Component
@ConditionalOnProperty(prefix = "app.channels.telegram", name = "enabled", havingValue = "true")
public class TelegramChannelAdapter implements ChannelAdapter {

  private final MessengerSender sender;
  private final MessengerCapabilities capabilities;
  private final SendErrorClassifier classifier;
  private final UpdateSource updateSource;

  public TelegramChannelAdapter(
      @org.springframework.lang.Nullable @Qualifier("telegramUpdateSource")
          UpdateSource updateSource,
      @Qualifier("defaultMessengerSender") MessengerSender sender,
      @Qualifier("defaultMessengerCapabilities") MessengerCapabilities capabilities,
      @Qualifier("defaultSendErrorClassifier") SendErrorClassifier classifier) {
    this.sender = Objects.requireNonNull(sender);
    this.capabilities = Objects.requireNonNull(capabilities);
    this.classifier = Objects.requireNonNull(classifier);
    this.updateSource = updateSource;
  }

  @Override
  public Channel channel() {
    return Channel.TELEGRAM;
  }

  @Override
  public MessengerSender sender() {
    return sender;
  }

  @Override
  public MessengerCapabilities capabilities() {
    return capabilities;
  }

  @Override
  public SendErrorClassifier classifier() {
    return classifier;
  }

  @Override
  public @Nullable UpdateSource updateSource() {
    return updateSource;
  }
}
