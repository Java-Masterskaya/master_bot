package ru.yandex.masterbot.adapter.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.UUID;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import ru.yandex.masterbot.domain.channel.Channel;
import ru.yandex.masterbot.domain.channel.Target;
import ru.yandex.masterbot.port.ButtonPayloadStore;
import ru.yandex.masterbot.port.ButtonPayloadStore.StoredButtonPayload;
import ru.yandex.masterbot.test.AbstractIntegrationTest;

class ButtonPayloadStoreIntegrationTest extends AbstractIntegrationTest {
  @Autowired private ButtonPayloadStore store;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private DataSource dataSource;
  @Autowired private PlatformTransactionManager transactionManager;

  @Test
  void commitsOpaquePayloadAndReadsRepeatedlyOnlyForOriginalTarget() {
    Target target = new Target(Channel.TELEGRAM, "4500000000");
    String payload = "{\"version\":2,\"text\":\"Ответ\\nстрока\"}" + "я🚀".repeat(1000);
    String token = store.save(target, "confirm", payload);

    assertThat(token.getBytes(StandardCharsets.UTF_8)).hasSizeBetween(1, 64);
    assertThat(store.find(target, token)).contains(new StoredButtonPayload("confirm", payload));
    assertThat(store.find(target, token)).contains(new StoredButtonPayload("confirm", payload));
    assertThat(store.find(new Target(Channel.TELEGRAM, "other"), token)).isEmpty();
    assertThat(store.find(new Target(Channel.YANDEX360, target.chatId()), token)).isEmpty();
    assertThat(store.find(target, "unknown")).isEmpty();
    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM button_payloads WHERE token = ?", Long.class, token))
        .isEqualTo(1L);
  }

  @Test
  void retainsTokenWhenOuterTransactionRollsBack() {
    Target target = new Target(Channel.TELEGRAM, "outer-rollback");
    String marker = "tg02-" + UUID.randomUUID();
    String token =
        new TransactionTemplate(transactionManager)
            .execute(status -> {
              jdbc.update(
                  "INSERT INTO channel_cursor (channel, cursor_value) VALUES (?, ?)", marker, "1");
              String saved = store.save(target, "confirm", "исходный payload 🚀");
              status.setRollbackOnly();
              return saved;
            });

    assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM channel_cursor WHERE channel = ?", Long.class, marker))
        .isZero();
    assertThat(store.find(target, token))
        .contains(new StoredButtonPayload("confirm", "исходный payload 🚀"));
  }

  @Test
  void upgradesV1WithoutLosingExistingDataAndEnforcesConstraints() throws SQLException {
    String schema = "tg02_" + UUID.randomUUID().toString().replace("-", "");
    try (Connection connection = dataSource.getConnection();
        Statement statement = connection.createStatement()) {
      Flyway.configure().dataSource(dataSource).defaultSchema(schema).target("1").load().migrate();
      statement.execute(
          "INSERT INTO "
              + schema
              + ".channel_cursor (channel, cursor_value) VALUES ('TELEGRAM', '123')");
      Flyway.configure().dataSource(dataSource).defaultSchema(schema).load().migrate();
      try (java.sql.ResultSet result =
          statement.executeQuery(
              "SELECT cursor_value FROM "
                  + schema
                  + ".channel_cursor WHERE channel = 'TELEGRAM'")) {
        assertThat(result.next()).isTrue();
        assertThat(result.getString(1)).isEqualTo("123");
      }
      statement.execute(
          "INSERT INTO " + schema + ".button_payloads VALUES ('token', 'TELEGRAM', '{}', NOW())");
      assertThatThrownBy(() ->
              statement.execute(
                  "INSERT INTO "
                      + schema
                      + ".button_payloads VALUES ('token', 'TELEGRAM', '{}', NOW())"))
          .isInstanceOf(SQLException.class);
      assertThatThrownBy(() ->
              statement.execute(
                  "INSERT INTO "
                      + schema
                      + ".button_payloads VALUES ('', 'TELEGRAM', '{}', NOW())"))
          .isInstanceOf(SQLException.class);
      assertThatThrownBy(() ->
              statement.execute(
                  "INSERT INTO "
                      + schema
                      + ".button_payloads VALUES (repeat('я', 33), 'TELEGRAM', '{}', NOW())"))
          .isInstanceOf(SQLException.class);
      assertThatThrownBy(() ->
              statement.execute(
                  "INSERT INTO "
                      + schema
                      + ".button_payloads VALUES ('array', 'TELEGRAM', '[]', NOW())"))
          .isInstanceOf(SQLException.class);
    }
  }
}
