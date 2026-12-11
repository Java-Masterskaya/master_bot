package ru.yandex.masterbot.application.dialog;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.util.ReflectionTestUtils;
import ru.yandex.masterbot.test.AbstractIntegrationTest;

class DialogServiceConfigurationIntegrationTest extends AbstractIntegrationTest {

  @Autowired private DialogServiceImpl dialogService;

  @Test
  void injectsManagersChatConfigurationFromApplicationYaml() {
    assertThat(ReflectionTestUtils.getField(dialogService, "managersChannel"))
        .isEqualTo("yandex360");

    assertThat(ReflectionTestUtils.getField(dialogService, "managersChatId"))
        .isEqualTo("test-managers-chat");
  }
}
