package ru.yandex.masterbot.adapter.nats;

import static org.assertj.core.api.Assertions.assertThat;

import io.nats.client.Connection;
import io.nats.client.JetStreamManagement;
import io.nats.client.Nats;
import io.nats.client.Options;
import io.nats.client.api.ConsumerInfo;
import io.nats.client.api.StreamConfiguration;
import io.nats.client.api.StreamInfo;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;
import ru.yandex.masterbot.config.AppProperties;

@Testcontainers
class JetStreamInitializerTest {

  @Container
  static final GenericContainer<?> NATS =
      new GenericContainer<>(DockerImageName.parse("nats:2-alpine"))
          .withCommand("-js")
          .withExposedPorts(4222);

  @Test
  void createsStreamAndConsumerIdempotently() throws Exception {
    String url = "nats://" + NATS.getHost() + ":" + NATS.getMappedPort(4222);

    try (Connection nc = Nats.connect(Options.builder().server(url).build());
        NatsConnector connector = new NatsConnector(testProperties(url))) {
      JetStreamManagement jsm = nc.jetStreamManagement();

      // Первый старт — создаёт стрим и консьюмер.
      JetStreamInitializer first = new JetStreamInitializer(connector, testProperties(url));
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
      JetStreamInitializer second = new JetStreamInitializer(connector, testProperties(url));
      second.init();

      assertThat(jsm.getStreamInfo("EVAL")).isNotNull();
      assertThat(jsm.getConsumerInfo("EVAL", "results")).isNotNull();
    }
  }

  @Test
  void keepsTenMinuteDeduplicationWindowInNewAndExistingStream() throws Exception {
    String url = "nats://" + NATS.getHost() + ":" + NATS.getMappedPort(4222);

    try (Connection nc = Nats.connect(Options.builder().server(url).build());
        NatsConnector connector = new NatsConnector(testProperties(url))) {
      JetStreamManagement jsm = nc.jetStreamManagement();
      new JetStreamInitializer(connector, testProperties(url)).init();
      assertThat(jsm.getStreamInfo("EVAL").getConfiguration().getDuplicateWindow())
          .isEqualTo(Duration.ofMinutes(10));

      jsm.updateStream(
          StreamConfiguration.builder(jsm.getStreamInfo("EVAL").getConfiguration())
              .duplicateWindow(Duration.ofMinutes(2))
              .build());
      new JetStreamInitializer(connector, testProperties(url)).init();

      assertThat(jsm.getStreamInfo("EVAL").getConfiguration().getDuplicateWindow())
          .isEqualTo(Duration.ofMinutes(10));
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
