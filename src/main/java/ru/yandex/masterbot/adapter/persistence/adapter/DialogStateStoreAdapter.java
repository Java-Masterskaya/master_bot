package ru.yandex.masterbot.adapter.persistence.adapter;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NonNull;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import ru.yandex.masterbot.adapter.persistence.entity.DialogStateEntity;
import ru.yandex.masterbot.adapter.persistence.entity.embeddable.DialogStateId;
import ru.yandex.masterbot.adapter.persistence.repository.DialogStatesJpaRepository;
import ru.yandex.masterbot.application.dialog.DialogKey;
import ru.yandex.masterbot.application.dialog.DialogStateStore;
import ru.yandex.masterbot.domain.brief.BriefField;
import ru.yandex.masterbot.domain.channel.Target;
import ru.yandex.masterbot.domain.dialog.DialogPhase;
import ru.yandex.masterbot.domain.dialog.DialogState;

/** Persistence-адаптер для хранения состояний диалогов в PostgreSQL. */
@Repository
@RequiredArgsConstructor
public class DialogStateStoreAdapter implements DialogStateStore {

  private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {};

  private final DialogStatesJpaRepository repository;
  private final ObjectMapper objectMapper;

  @NonNull
  @Override
  @Transactional(readOnly = true)
  public Optional<DialogState> find(@NonNull DialogKey key) {
    DialogStateId id = toId(key);

    return repository.findById(id).map(this::toDomain);
  }

  @Override
  @Transactional
  public void save(@NonNull DialogKey key, @NonNull DialogState state) {
    validateOwnership(key, state);

    DialogStateId id = toId(key);
    DialogStateEntity entity =
        repository.findById(id).orElseGet(() -> DialogStateEntity.builder().id(id).build());

    entity.setState(state.phase().name());
    entity.setData(toData(state));

    repository.save(entity);
  }

  @Override
  @Transactional
  public void delete(@NonNull DialogKey key) {
    repository.deleteById(toId(key));
  }

  private DialogState toDomain(DialogStateEntity entity) {
    PersistedDialogState data =
        objectMapper.convertValue(entity.getData(), PersistedDialogState.class);

    return new DialogState(
        data.currentField(),
        data.answers(),
        data.draftVersion(),
        data.lastActivityAt(),
        data.target(),
        data.phase());
  }

  private Map<String, Object> toData(DialogState state) {
    PersistedDialogState data =
        new PersistedDialogState(
            state.currentField(),
            state.answers(),
            state.draftVersion(),
            state.lastActivityAt(),
            state.target(),
            state.phase());

    return objectMapper.convertValue(data, MAP_TYPE);
  }

  private DialogStateId toId(DialogKey key) {
    return new DialogStateId(key.channel().name(), key.userId());
  }

  private void validateOwnership(DialogKey key, DialogState state) {
    if (key.channel() != state.target().channel()) {
      throw new IllegalArgumentException("канал ключа не совпадает с каналом состояния");
    }
  }

  private record PersistedDialogState(
      BriefField currentField,
      Map<BriefField, String> answers,
      long draftVersion,
      Instant lastActivityAt,
      Target target,
      DialogPhase phase) {}
}
