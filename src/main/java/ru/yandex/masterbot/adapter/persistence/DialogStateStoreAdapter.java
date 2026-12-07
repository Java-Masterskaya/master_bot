package ru.yandex.masterbot.adapter.persistence;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.EnumMap;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import ru.yandex.masterbot.adapter.persistence.entity.DialogStateEntity;
import ru.yandex.masterbot.adapter.persistence.entity.DialogStateEntityId;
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
  private final ObjectMapper objectMapper;

  public DialogStateStoreAdapter(DialogStateJpaRepository repository, ObjectMapper objectMapper) {
    this.repository = repository;
    this.objectMapper = objectMapper;
  }

  @Override
  @Transactional(readOnly = true)
  public Optional<DialogState> find(Channel channel, String chatId) {
    return repository.findById(new DialogStateEntityId(channel.name(), chatId)).map(this::toDomain);
  }

  @Override
  @Transactional
  public void save(DialogState state) {
    DialogStateEntity entity = new DialogStateEntity();
    entity.setChannel(state.target().channel().name());
    entity.setUserId(state.target().chatId());
    entity.setState(state.phase().name());

    Map<String, Object> data = new java.util.HashMap<>();
    data.put("draftVersion", state.draftVersion());
    data.put("currentField", state.currentField().name());
    data.put("lastActivityAt", state.lastActivityAt().toString());

    Map<String, String> answersMap = new java.util.HashMap<>();
    state.answers().forEach((k, v) -> answersMap.put(k.name(), v));
    data.put("answers", answersMap);

    entity.setData(data);
    entity.setUpdatedAt(Instant.now());
    repository.save(entity);
  }

  private DialogState toDomain(DialogStateEntity entity) {
    Map<String, Object> data = entity.getData();

    long draftVersion = ((Number) data.getOrDefault("draftVersion", 0)).longValue();
    BriefField currentField = BriefField.valueOf((String) data.get("currentField"));
    Instant lastActivityAt = Instant.parse((String) data.get("lastActivityAt"));
    Channel channel = Channel.valueOf(entity.getChannel());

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
        new Target(channel, entity.getUserId()),
        DialogPhase.valueOf(entity.getState()));
  }
}
