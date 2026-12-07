package ru.yandex.masterbot.adapter.persistence;

import java.time.Instant;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import ru.yandex.masterbot.adapter.persistence.entity.DialogStateEntity;
import ru.yandex.masterbot.adapter.persistence.entity.embeddable.DialogStateId;
import ru.yandex.masterbot.adapter.persistence.repository.DialogStateJpaRepository;
import ru.yandex.masterbot.application.dialog.DialogStateStore;
import ru.yandex.masterbot.domain.brief.BriefField;
import ru.yandex.masterbot.domain.channel.Channel;
import ru.yandex.masterbot.domain.channel.Target;
import ru.yandex.masterbot.domain.dialog.DialogPhase;
import ru.yandex.masterbot.domain.dialog.DialogState;

@Repository
public class DialogStateStoreAdapter implements DialogStateStore {
  private final DialogStateJpaRepository repository;

  public DialogStateStoreAdapter(DialogStateJpaRepository repository) {
    this.repository = repository;
  }

  @Override
  @Transactional(readOnly = true)
  public Optional<DialogState> find(Target target) {
    DialogStateId id = new DialogStateId(target.channel().name(), target.chatId());
    return repository.findById(id).map(this::toDomain);
  }

  @Override
  @Transactional
  public void save(DialogState state) {
    DialogStateId id = new DialogStateId(state.target().channel().name(), state.target().chatId());

    DialogStateEntity entity =
        DialogStateEntity.builder()
            .id(id)
            .state(state.phase().name())
            .data(mapToJson(state))
            .build();

    repository.save(entity);
  }

  @Override
  @Transactional
  public void delete(Target target) {
    repository.deleteById(new DialogStateId(target.channel().name(), target.chatId()));
  }

  private Map<String, Object> mapToJson(DialogState state) {
    Map<String, Object> data = new HashMap<>();
    data.put("draftVersion", state.draftVersion());
    data.put("currentField", state.currentField().name());
    data.put("lastActivityAt", state.lastActivityAt().toString());

    Map<String, String> answersMap = new HashMap<>();
    state.answers().forEach((k, v) -> answersMap.put(k.name(), v));
    data.put("answers", answersMap);

    return data;
  }

  @SuppressWarnings("unchecked")
  private DialogState toDomain(DialogStateEntity entity) {
    Map<String, Object> data = entity.getData();

    long draftVersion = ((Number) data.getOrDefault("draftVersion", 0)).longValue();
    BriefField currentField = BriefField.valueOf((String) data.get("currentField"));
    Instant lastActivityAt = Instant.parse((String) data.get("lastActivityAt"));

    Channel channel = Channel.valueOf(entity.getId().getChannel());

    Map<BriefField, String> answers = new EnumMap<>(BriefField.class);
    Map<String, String> answersMap = (Map<String, String>) data.get("answers");
    if (answersMap != null) {
      answersMap.forEach((k, v) -> answers.put(BriefField.valueOf(k), v));
    }

    return new DialogState(
        currentField,
        answers,
        draftVersion,
        lastActivityAt,
        new Target(channel, entity.getId().getUserId()),
        DialogPhase.valueOf(entity.getState()));
  }
}
