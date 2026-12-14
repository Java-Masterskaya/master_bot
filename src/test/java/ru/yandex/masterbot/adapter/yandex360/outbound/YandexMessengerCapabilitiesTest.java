package ru.yandex.masterbot.adapter.yandex360.outbound;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class YandexMessengerCapabilitiesTest {

  private final YandexMessengerCapabilities capabilities = new YandexMessengerCapabilities();

  @Test
  void exposesYandexCapabilities() {
    assertEquals(6000, capabilities.maxTextLength());
    assertTrue(capabilities.supportsButtons());
    assertTrue(capabilities.supportsIdempotency());
  }
}
