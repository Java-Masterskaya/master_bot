package ru.yandex.masterbot.config;

import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.core.WireMockConfiguration;
import java.time.Duration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

class RestClientConfigurationTest {

  private static final String TOKEN = "test-token";

  private WireMockServer wireMockServer;

  @BeforeEach
  void setUp() {
    wireMockServer = new WireMockServer(WireMockConfiguration.options().dynamicPort());
    wireMockServer.start();
  }

  @AfterEach
  void tearDown() {
    wireMockServer.stop();
  }

  @Test
  void shouldUseConfiguredBaseUrlAndAuthorizationToken() {
    wireMockServer.stubFor(
        get(urlPathEqualTo("/bot/v1/messages/getUpdates/"))
            .withQueryParam("offset", equalTo("0"))
            .withQueryParam("limit", equalTo("10"))
            .withHeader(HttpHeaders.AUTHORIZATION, equalTo("OAuth " + TOKEN))
            .willReturn(
                okJson(
                    """
                    {
                    	"ok": true,
                    	"result": []
                    }
                    """)));

    ApplicationContextRunner runner =
        new ApplicationContextRunner()
            .withUserConfiguration(PropertiesConfiguration.class, YandexClientConfig.class)
            .withBean(RestClient.Builder.class, RestClient::builder)
            .withPropertyValues(
                // Database
                "app.db.url=jdbc:test",
                "app.db.username=user",
                "app.db.password=db-secret",

                // Application tokens
                "app.admin.token=admin-secret",
                "app.intake.token=intake-secret",

                // NATS
                "app.nats.url=nats://localhost:4222",

                // Telegram disabled
                "app.channels.telegram.enabled=false",

                // Yandex360 enabled
                "app.channels.yandex360.enabled=true",
                "app.channels.yandex360.base-url=" + wireMockServer.baseUrl() + "/bot/v1",
                "app.channels.yandex360.token=" + TOKEN,
                "app.channels.yandex360.mode=WEBHOOK",

                // Polling
                "app.polling.initial-backoff=1s",
                "app.polling.max-backoff=30s",
                "app.polling.idle-delay=250ms",
                "app.polling.stop-timeout=10s",
                "app.polling.backoff-jitter=0.2",

                // Managers chat
                "app.managers-chat.channel=yandex360",
                "app.managers-chat.chat-id=test-chat",

                // Evaluation
                "app.evaluation.enabled=false");

    runner.run(context -> {
      assertThat(context).hasNotFailed();
      assertThat(context).hasBean("yandexRestClient");

      RestClient client = context.getBean("yandexRestClient", RestClient.class);

      String response =
          client
              .get()
              .uri(uriBuilder ->
                  uriBuilder
                      .path("/messages/getUpdates/")
                      .queryParam("offset", 0)
                      .queryParam("limit", 10)
                      .build())
              .retrieve()
              .body(String.class);

      assertThat(response).contains("\"ok\": true");

      // Проверяем, что запрос пришёл на WireMock с нужными параметрами
      // и заголовком авторизации.
      wireMockServer.verify(
          getRequestedFor(urlPathEqualTo("/bot/v1/messages/getUpdates/"))
              .withQueryParam("offset", equalTo("0"))
              .withQueryParam("limit", equalTo("10"))
              .withHeader(HttpHeaders.AUTHORIZATION, equalTo("OAuth " + TOKEN)));
    });
  }

  @Test
  void doesNotWaitForSilentServerForever() {
    wireMockServer.stubFor(
        get(urlPathEqualTo("/slow")).willReturn(okJson("{}").withFixedDelay(20_000)));
    var channel =
        new AppProperties.Channel(
            true, wireMockServer.baseUrl(), TOKEN, AppProperties.Mode.POLLING);
    var properties =
        new AppProperties(
            null, null, null, null, new AppProperties.Channels(null, channel), null, null, null);
    RestClient client = new YandexClientConfig().yandexRestClient(RestClient.builder(), properties);

    assertTimeoutPreemptively(
        Duration.ofSeconds(15),
        () ->
            assertThatThrownBy(() -> client.get().uri("/slow").retrieve().toBodilessEntity())
                .isInstanceOf(ResourceAccessException.class));
  }

  @Configuration(proxyBeanMethods = false)
  @EnableConfigurationProperties(AppProperties.class)
  static class PropertiesConfiguration {}
}
