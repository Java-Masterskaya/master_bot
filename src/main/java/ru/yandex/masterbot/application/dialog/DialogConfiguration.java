package ru.yandex.masterbot.application.dialog;

import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import ru.yandex.masterbot.domain.dialog.BriefDialog;

/** Конфигурация компонентов диалогового сценария. */
@Configuration(proxyBeanMethods = false)
public class DialogConfiguration {

  @Bean
  public BriefDialog briefDialog() {
    return new BriefDialog();
  }

  @Bean
  public Clock clock() {
    return Clock.systemUTC();
  }
}
