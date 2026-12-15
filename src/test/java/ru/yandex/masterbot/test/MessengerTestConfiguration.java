package ru.yandex.masterbot.test;

import java.util.Objects;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import ru.yandex.masterbot.port.MessengerSender;

@TestConfiguration(proxyBeanMethods = false)
public class MessengerTestConfiguration {

  @Bean
  @Primary
  @Qualifier("defaultMessengerSender")
  MessengerSender testMessengerSender() {
    return message -> Objects.requireNonNull(message, "сообщение не должно быть null");
  }
}
