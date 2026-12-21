package ru.yandex.masterbot.adapter.telegram.webhook;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import ru.yandex.masterbot.adapter.telegram.inbound.TelegramUpdateProcessor;
import ru.yandex.masterbot.application.channel.IncomingEventProcessor;
import ru.yandex.masterbot.config.*;
import ru.yandex.masterbot.domain.channel.Channel;
import ru.yandex.masterbot.port.ChannelLock;

@WebMvcTest(TelegramWebhookController.class)
@EnableConfigurationProperties(TelegramWebhookProperties.class)
@Import({
  SecurityConfig.class,
  AdminTokenFilter.class,
  IntakeTokenFilter.class,
  RateLimitFilter.class,
  RequestSizeLimitFilter.class
})
@TestPropertySource(
    properties = {
      "app.channels.telegram.enabled=true",
      "app.channels.telegram.mode=webhook",
      "app.channels.telegram.webhook.url=https://example.org/hook",
      "app.channels.telegram.webhook.secret-token=webhook-secret",
      "app.admin.token=admin",
      "app.intake.token=intake"
    })
class TelegramWebhookSecurityTest {
  @Autowired private MockMvc mvc;
  @MockitoBean private ChannelLock lock;
  @MockitoBean private TelegramDeliveryLifecycle delivery;
  @MockitoBean private TelegramUpdateProcessor updates;
  @MockitoBean private IncomingEventProcessor events;

  @BeforeEach
  void setUp() {
    when(delivery.isReady()).thenReturn(true);
    when(lock.tryAcquire(Channel.TELEGRAM)).thenReturn(true);
    when(lock.isHeld(Channel.TELEGRAM)).thenReturn(true);
    when(updates.process(any())).thenReturn(Optional.empty());
  }

  @Test
  void authenticatesBeforeReadingBodyAndDoesNotAcceptAdminToken() throws Exception {
    mvc.perform(
            post(TelegramWebhookController.PATH)
                .contentType(MediaType.APPLICATION_JSON)
                .content("broken"))
        .andExpect(status().isUnauthorized());
    mvc.perform(
            post(TelegramWebhookController.PATH)
                .header("Authorization", "Bearer admin")
                .header("X-Telegram-Bot-Api-Secret-Token", "wrong")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}"))
        .andExpect(status().isUnauthorized());
    mvc.perform(
            post(TelegramWebhookController.PATH)
                .header("X-Telegram-Bot-Api-Secret-Token", "webhook-secret", "webhook-secret")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}"))
        .andExpect(status().isUnauthorized());
    verifyNoInteractions(updates, events);
  }

  @Test
  void acceptsIgnoredUpdateAndRejectsMalformedRequests() throws Exception {
    for (String invalid :
        new String[] {"{}", "null", "[]", "{\"update_id\":1.5}", "{\"update_id\":-1}", "broken"}) {
      mvc.perform(
              post(TelegramWebhookController.PATH)
                  .header("X-Telegram-Bot-Api-Secret-Token", "webhook-secret")
                  .contentType(MediaType.APPLICATION_JSON)
                  .content(invalid))
          .andExpect(status().isBadRequest());
    }
    mvc.perform(
            post(TelegramWebhookController.PATH)
                .header("X-Telegram-Bot-Api-Secret-Token", "webhook-secret")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"update_id\":1,\"edited_message\":{}}"))
        .andExpect(status().isOk());
    mvc.perform(get("/api/v1/stats").header("X-Telegram-Bot-Api-Secret-Token", "webhook-secret"))
        .andExpect(status().isUnauthorized());
  }
}
