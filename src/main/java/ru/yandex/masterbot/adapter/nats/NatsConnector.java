package ru.yandex.masterbot.adapter.nats;

import io.nats.client.Connection;
import io.nats.client.JetStream;
import io.nats.client.Nats;
import io.nats.client.Options;
import java.io.IOException;
import java.time.Duration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import ru.yandex.masterbot.config.AppProperties;

/**
 * Держит соединение с NATS.
 *
 * <p>Первое подключение выполняет {@link JetStreamInitializer} в фоне: недоступный брокер не должен
 * мешать старту сервиса и приёму заявок. Дальше соединение восстанавливает сам клиент.
 */
@Component
@ConditionalOnProperty(name = "app.evaluation.enabled", havingValue = "true")
public class NatsConnector implements AutoCloseable {

  private final Options options;
  private volatile Connection connection;

  public NatsConnector(AppProperties properties) {
    this.options =
        Options.builder()
            .server(properties.nats().url())
            .maxReconnects(-1)
            .reconnectWait(Duration.ofSeconds(5))
            .build();
  }

  synchronized void connect() throws IOException, InterruptedException {
    if (connection == null) {
      connection = Nats.connect(options);
    }
  }

  Connection connection() throws IOException {
    Connection current = connection;
    if (current == null) {
      throw new IOException("NATS is not connected yet");
    }
    return current;
  }

  JetStream jetStream() throws IOException {
    return connection().jetStream();
  }

  @Override
  public synchronized void close() throws InterruptedException {
    if (connection != null) {
      connection.close();
    }
  }
}
