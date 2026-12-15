package ru.yandex.masterbot.adapter.persistence.adapter;

import org.jspecify.annotations.NonNull;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import ru.yandex.masterbot.adapter.persistence.entity.ChannelCursorEntity;
import ru.yandex.masterbot.adapter.persistence.repository.ChannelCursorJpaRepository;
import ru.yandex.masterbot.application.channel.ChannelCursorStore;
import ru.yandex.masterbot.domain.channel.Channel;

/**
 * Persistence-адаптер для хранения курсоров каналов.
 *
 * <p>Реализует порт ChannelCursorStore через Spring Data JPA.
 *
 * <p>Для каждого канала хранится один актуальный курсор. Курсор используется polling lifecycle для
 * продолжения опроса с последней подтверждённой позиции.
 *
 * <p>Курсор должен обновляться только после успешной обработки всей полученной пачки событий.
 */
@Repository
public class ChannelCursorStoreAdapter implements ChannelCursorStore {

  private final ChannelCursorJpaRepository repository;

  public ChannelCursorStoreAdapter(ChannelCursorJpaRepository repository) {
    this.repository = repository;
  }

  /**
   * Получает последний сохранённый курсор канала.
   *
   * @return курсор или null, если канал ещё не опрашивался
   */
  @Override
  @Transactional(readOnly = true)
  public String get(@NonNull Channel channel) {
    return repository
        .findById(channel.name())
        .map(ChannelCursorEntity::getCursorValue)
        .orElse(null);
  }

  /**
   * Сохраняет новый курсор канала.
   *
   * <p>Если запись уже существует, обновляет её. Если записи нет, создаёт новую.
   */
  @Override
  @Transactional
  public void save(@NonNull Channel channel, @NonNull String cursor) {
    ChannelCursorEntity entity =
        repository
            .findById(channel.name())
            .orElseGet(() ->
                ChannelCursorEntity.builder().channel(channel.name()).cursorValue(cursor).build());

    entity.setCursorValue(cursor);

    repository.save(entity);
  }
}
