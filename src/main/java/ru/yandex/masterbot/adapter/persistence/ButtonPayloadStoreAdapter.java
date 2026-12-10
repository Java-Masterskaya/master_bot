package ru.yandex.masterbot.adapter.persistence;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import ru.yandex.masterbot.adapter.persistence.entity.ButtonPayloadEntity;
import ru.yandex.masterbot.adapter.persistence.repository.ButtonPayloadJpaRepository;
import ru.yandex.masterbot.domain.channel.Target;
import ru.yandex.masterbot.port.ButtonPayloadStore;

/** Сохраняет данные до сетевой отправки; повторное чтение не потребляет токен. */
@Repository
public class ButtonPayloadStoreAdapter implements ButtonPayloadStore {
  private final ButtonPayloadJpaRepository repository;
  private final TransactionTemplate saveTransaction;

  public ButtonPayloadStoreAdapter(
      ButtonPayloadJpaRepository repository, PlatformTransactionManager transactionManager) {
    this.repository = repository;
    this.saveTransaction = new TransactionTemplate(transactionManager);
    this.saveTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
  }

  @Override
  public String save(Target target, String actionId, String payload) {
    validateJsonbString(target.chatId());
    validateJsonbString(actionId);
    validateJsonbString(payload);
    String token = UUID.randomUUID().toString();
    saveTransaction.executeWithoutResult(status ->
        repository.saveAndFlush(
            new ButtonPayloadEntity(
                token,
                target.channel().name(),
                Map.of("chatId", target.chatId(), "actionId", actionId, "payload", payload),
                Instant.now())));
    return token;
  }

  @Override
  @Transactional(readOnly = true)
  public Optional<StoredButtonPayload> find(Target target, String token) {
    return repository
        .findById(token)
        .filter(entity -> entity.getChannel().equals(target.channel().name()))
        .filter(entity -> target.chatId().equals(entity.getPayload().get("chatId")))
        .map(entity ->
            new StoredButtonPayload(
                entity.getPayload().get("actionId"), entity.getPayload().get("payload")));
  }

  @Override
  @Transactional
  public int deleteOlderThan(Instant threshold) {
    return repository.deleteByCreatedAtBefore(threshold);
  }

  /**
   * PostgreSQL JSONB не допускает нулевой символ и непарные суррогаты UTF-16. Проверяем строки до
   * записи в БД, чтобы исключить утечку payload через диагностические сообщения при ошибке
   * сохранения.
   */
  private static void validateJsonbString(String value) {
    if (value == null) {
      throw new IllegalArgumentException("Строка кнопки не должна быть null");
    }
    for (int index = 0; index < value.length(); index++) {
      char current = value.charAt(index);
      if (current == 0 || Character.isLowSurrogate(current)) {
        throw new IllegalArgumentException("Строка кнопки несовместима с PostgreSQL JSONB");
      }
      if (Character.isHighSurrogate(current)) {
        if (index + 1 >= value.length() || !Character.isLowSurrogate(value.charAt(index + 1))) {
          throw new IllegalArgumentException("Строка кнопки несовместима с PostgreSQL JSONB");
        }
        index++;
      }
    }
  }
}
