package ru.yandex.masterbot.config;

import java.net.http.HttpClient;
import java.time.Duration;
import org.jspecify.annotations.NonNull;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "app.channels.yandex360", name = "enabled", havingValue = "true")
public class YandexClientConfig {

  private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(5);
  private static final Duration READ_TIMEOUT = Duration.ofSeconds(10);

  @Bean
  @Qualifier("yandexRestClient")
  public RestClient yandexRestClient(
      RestClient.@NonNull Builder builder, @NonNull AppProperties appProperties) {

    var yandex = appProperties.channels().yandex360();
    var requestFactory =
        new JdkClientHttpRequestFactory(
            HttpClient.newBuilder().connectTimeout(CONNECT_TIMEOUT).build());
    requestFactory.setReadTimeout(READ_TIMEOUT);

    return builder
        .requestFactory(requestFactory)
        .baseUrl(yandex.baseUrl())
        .defaultHeader(HttpHeaders.AUTHORIZATION, "OAuth " + yandex.token())
        .build();
  }
}
