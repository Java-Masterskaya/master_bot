package ru.yandex.masterbot.adapter.nats;

import static org.assertj.core.api.Assertions.assertThat;

import io.nats.client.Connection;
import io.nats.client.JetStreamManagement;
import io.nats.client.Nats;
import io.nats.client.Options;
import io.nats.client.api.ConsumerInfo;
import io.nats.client.api.StreamInfo;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;
import ru.yandex.masterbot.config.AppProperties;

@Testcontainers
@TestPropertySource(properties = "app.nats.enabled=true")
class JetStreamInitializerTest {

  @Container
  static final GenericContainer<?> NATS =
      new GenericContainer<>(DockerImageName.parse("nats:2-alpine"))
          .withCommand("-js")
          .withExposedPorts(4222);

  @Test
  void createsStreamAndConsumerIdempotently() throws Exception {
    String url = "nats://" + NATS.getHost() + ":" + NATS.getMappedPort(4222);

    try (Connection nc = Nats.connect(Options.builder().server(url).build())) {
      JetStreamManagement jsm = nc.jetStreamManagement();

      // Первый старт — создаёт стрим и консьюмер.
      JetStreamInitializer first = new JetStreamInitializer(jsm, testProperties(url));
      first.init();

      StreamInfo streamInfo = jsm.getStreamInfo("EVAL");
      assertThat(streamInfo).isNotNull();
      assertThat(streamInfo.getConfiguration().getSubjects())
          .contains("eval.requests.v1", "eval.results.v1");

      ConsumerInfo consumerInfo = jsm.getConsumerInfo("EVAL", "results");
      assertThat(consumerInfo).isNotNull();
      assertThat(consumerInfo.getConsumerConfiguration().getFilterSubject())
          .isEqualTo("eval.results.v1");

      // Второй старт — не падает и не пересоздаёт.
      JetStreamInitializer second = new JetStreamInitializer(jsm, testProperties(url));
      second.init();

      assertThat(jsm.getStreamInfo("EVAL")).isNotNull();
      assertThat(jsm.getConsumerInfo("EVAL", "results")).isNotNull();
    }
  }

  private static AppProperties testProperties(String url) {
    return new AppProperties(
        null,
        null,
        null,
        new AppProperties.Nats(
            url,
            new AppProperties.Nats.Stream(
                "EVAL", java.util.List.of("eval.requests.v1", "eval.results.v1")),
            new AppProperties.Nats.Consumer("results", "eval.results.v1")),
        null,
        null,
        null,
        null);
  }
}
