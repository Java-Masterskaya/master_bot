package ru.yandex.masterbot.adapter.nats;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;
import ru.yandex.masterbot.test.AbstractIntegrationTest;

@Testcontainers
@SpringBootTest
class NatsContextLoadTest extends AbstractIntegrationTest {

  @SuppressWarnings("resource")
  @Container
  static final GenericContainer<?> NATS =
      new GenericContainer<>(DockerImageName.parse("nats:2-alpine"))
          .withCommand("-js")
          .withExposedPorts(4222);

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    registry.add("app.nats.enabled", () -> "true");
    registry.add("app.nats.url", () -> "nats://" + NATS.getHost() + ":" + NATS.getMappedPort(4222));
  }

  @Test
  void contextLoadsWithNatsEnabled() {}
}
