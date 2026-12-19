package ru.yandex.masterbot.application.dialog;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import ru.yandex.masterbot.config.AppProperties;
import ru.yandex.masterbot.test.AbstractIntegrationTest;

class DialogServiceConfigurationIntegrationTest extends AbstractIntegrationTest {

  @Autowired private AppProperties properties;

  @Test
  void injectsManagersChatConfigurationFromApplicationYaml() {
    assertThat(properties.managersChat().channel()).isEqualTo("yandex360");
    assertThat(properties.managersChat().chatId()).isEqualTo("test-managers-chat");
  }
}
