package ru.yandex.masterbot.config;

import java.util.Map;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import ru.yandex.masterbot.adapter.common.DefaultMessengerCapabilities;
import ru.yandex.masterbot.adapter.common.DefaultSendErrorClassifier;
import ru.yandex.masterbot.adapter.common.MessengerSenderStub;
import ru.yandex.masterbot.adapter.telegram.outbound.TelegramMessengerCapabilities;
import ru.yandex.masterbot.adapter.yandex360.outbound.YandexMessengerCapabilities;
import ru.yandex.masterbot.application.channel.ChannelCapabilities;
import ru.yandex.masterbot.domain.channel.Channel;
import ru.yandex.masterbot.port.MessengerCapabilities;
import ru.yandex.masterbot.port.MessengerSender;
import ru.yandex.masterbot.port.SendErrorClassifier;

@Configuration(proxyBeanMethods = false)
public class MessengerConfiguration {

  @Bean
  @Qualifier("defaultMessengerSender")
  public MessengerSender messengerSender() {
    return new MessengerSenderStub();
  }

  @Bean
  @Qualifier("defaultMessengerCapabilities")
  public MessengerCapabilities defaultMessengerCapabilities() {
    return new DefaultMessengerCapabilities(4096, true, true);
  }

  @Bean
  @Qualifier("defaultSendErrorClassifier")
  public SendErrorClassifier defaultSendErrorClassifier() {
    return new DefaultSendErrorClassifier();
  }

  @Bean
  public ChannelCapabilities notificationCapabilities() {
    return new ChannelCapabilities(
        Map.of(
            Channel.TELEGRAM, new TelegramMessengerCapabilities(),
            Channel.YANDEX360, new YandexMessengerCapabilities()));
  }
}
