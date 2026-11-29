package ru.yandex.masterbot.config;

import org.jspecify.annotations.NonNull;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.web.client.RestClient;

@Configuration
public class RestClientConfiguration {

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
