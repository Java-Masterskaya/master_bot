package ru.yandex.masterbot.config;

import org.jspecify.annotations.NonNull;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.web.client.RestClient;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "app.channels.yandex360", name = "enabled", havingValue = "true")
public class YandexClientConfig {

  @Bean
  @Qualifier("yandexRestClient")
  public RestClient yandexRestClient(
      RestClient.@NonNull Builder builder, @NonNull AppProperties appProperties) {

    var yandex = appProperties.channels().yandex360();

    return builder
        .baseUrl(yandex.baseUrl())
        .defaultHeader(HttpHeaders.AUTHORIZATION, "OAuth " + yandex.token())
        .build();
  }
}
