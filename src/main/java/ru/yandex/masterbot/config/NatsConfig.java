package ru.yandex.masterbot.config;

import io.nats.client.Connection;
import io.nats.client.JetStream;
import io.nats.client.JetStreamManagement;
import io.nats.client.Nats;
import io.nats.client.Options;
import java.io.IOException;
import java.time.Duration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
@ConditionalOnProperty(name = "app.nats.enabled", havingValue = "true", matchIfMissing = true)
public class NatsConfig {

  @Bean(destroyMethod = "close")
  public Connection natsConnection(AppProperties properties) throws Exception {
    Options options =
        Options.builder()
            .server(properties.nats().url())
            .maxReconnects(-1)
            .reconnectWait(Duration.ofSeconds(5))
            .build();
    return Nats.connectReconnectOnConnect(options);
  }

  @Bean
  public JetStreamManagement jetStreamManagement(Connection connection) throws IOException {
    return connection.jetStreamManagement();
  }

  @Bean
  public JetStream jetStream(Connection connection) throws IOException {
    return connection.jetStream();
  }
}
