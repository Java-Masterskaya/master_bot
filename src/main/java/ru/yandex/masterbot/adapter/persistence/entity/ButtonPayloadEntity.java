package ru.yandex.masterbot.adapter.persistence.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Map;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** Сохранённое действие кнопки; токен является строковым ключом по контракту ТЗ. */
@Entity
@Table(name = "button_payloads")
public class ButtonPayloadEntity {
  @Id
  @Column(nullable = false, length = 64)
  private String token;

  @Column(nullable = false, length = 50)
  private String channel;

  @JdbcTypeCode(SqlTypes.JSON)
  @Column(nullable = false, columnDefinition = "jsonb")
  private Map<String, String> payload;

  @Column(name = "created_at", nullable = false, updatable = false)
  private Instant createdAt;

  protected ButtonPayloadEntity() {}

  public ButtonPayloadEntity(
      String token, String channel, Map<String, String> payload, Instant createdAt) {
    this.token = token;
    this.channel = channel;
    this.payload = Map.copyOf(payload);
    this.createdAt = createdAt;
  }

  public String getChannel() {
    return channel;
  }

  public Map<String, String> getPayload() {
    return Map.copyOf(payload);
  }

  @Override
  public String toString() {
    return "ButtonPayloadEntity[***]";
  }
}
