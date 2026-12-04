package ru.yandex.masterbot;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.context.ActiveProfiles;
import org.testcontainers.containers.PostgreSQLContainer;

@SpringBootTest
@ActiveProfiles("test")
public abstract class AbstractIntegrationTest {

  @SuppressWarnings("resource")
  @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES =
      new PostgreSQLContainer<>("postgres:16-alpine")
          .withDatabaseName("application_test")
          .withUsername("test")
          .withPassword("test");

  // Общий контейнер для всех тестовых классов с учётом кэширования Spring-контекста.
  static {
    POSTGRES.start();
  }
}
