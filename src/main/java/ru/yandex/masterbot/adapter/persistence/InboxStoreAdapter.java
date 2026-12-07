package ru.yandex.masterbot.adapter.persistence;

import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import ru.yandex.masterbot.adapter.persistence.repository.ChannelInboxJpaRepository;
import ru.yandex.masterbot.application.dialog.InboxStore;

@Repository
public class InboxStoreAdapter implements InboxStore {
  private final ChannelInboxJpaRepository repository;

  public InboxStoreAdapter(ChannelInboxJpaRepository repository) {
    this.repository = repository;
  }

  @Override
  @Transactional(propagation = Propagation.MANDATORY)
  public boolean tryInsert(String channel, String updateId, String payloadJson) {
    int inserted = repository.insertIfAbsent(channel, updateId, payloadJson);
    return inserted > 0;
  }
}
