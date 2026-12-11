package ru.yandex.masterbot.adapter.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.InvalidDataAccessApiUsageException;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.annotation.Transactional;
import ru.yandex.masterbot.application.dialog.DialogKey;
import ru.yandex.masterbot.application.dialog.DialogStateStore;
import ru.yandex.masterbot.domain.brief.BriefField;
import ru.yandex.masterbot.domain.channel.Channel;
import ru.yandex.masterbot.domain.channel.Target;
import ru.yandex.masterbot.domain.dialog.DialogPhase;
import ru.yandex.masterbot.domain.dialog.DialogState;
import ru.yandex.masterbot.test.AbstractIntegrationTest;

@Transactional
@TestPropertySource(properties = "spring.datasource.hikari.pool-name=dialog-state-store-test")
class DialogStateStoreIntegrationTest extends AbstractIntegrationTest {

  @Autowired private DialogStateStore store;

  @Test
  void savesAndRestoresDialogState() {
    DialogKey key = key(Channel.TELEGRAM, "user-1");
    DialogState state = state(Channel.TELEGRAM, "chat-1");

    store.save(key, state);

    assertThat(store.find(key)).contains(state);
  }

  @Test
  void updatesExistingDialogState() {
    DialogKey key = key(Channel.TELEGRAM, "user-1");
    DialogState initial = state(Channel.TELEGRAM, "chat-1");
    DialogState updated =
        new DialogState(
            BriefField.CUSTOMER_ORGANIZATION,
            Map.of(BriefField.PROJECT_NAME, "Example project"),
            1,
            Instant.parse("2026-12-01T12:00:00Z"),
            new Target(Channel.TELEGRAM, "chat-1"),
            DialogPhase.ASKING);

    store.save(key, initial);
    store.save(key, updated);

    assertThat(store.find(key)).contains(updated);
  }

  @Test
  void isolatesStatesByChannelAndUser() {
    DialogKey telegramKey = key(Channel.TELEGRAM, "same-user");
    DialogKey yandexKey = key(Channel.YANDEX360, "same-user");
    DialogKey anotherUserKey = key(Channel.TELEGRAM, "another-user");

    store.save(telegramKey, state(Channel.TELEGRAM, "telegram-chat"));
    store.save(yandexKey, state(Channel.YANDEX360, "yandex-chat"));
    store.save(anotherUserKey, state(Channel.TELEGRAM, "another-chat"));

    assertThat(store.find(telegramKey)).isPresent();
    assertThat(store.find(yandexKey)).isPresent();
    assertThat(store.find(anotherUserKey)).isPresent();
  }

  @Test
  void deletesOnlyRequestedUsersState() {
    DialogKey firstKey = key(Channel.TELEGRAM, "user-1");
    DialogKey secondKey = key(Channel.TELEGRAM, "user-2");

    store.save(firstKey, state(Channel.TELEGRAM, "chat-1"));
    store.save(secondKey, state(Channel.TELEGRAM, "chat-2"));

    store.delete(firstKey);

    assertThat(store.find(firstKey)).isEmpty();
    assertThat(store.find(secondKey)).isPresent();
  }

  @Test
  void deletingMissingStateDoesNotFail() {
    store.delete(key(Channel.TELEGRAM, "missing-user"));

    assertThat(store.find(key(Channel.TELEGRAM, "missing-user"))).isEmpty();
  }

  @Test
  void rejectsStateFromAnotherChannel() {
    DialogKey key = key(Channel.TELEGRAM, "user-1");
    DialogState state = state(Channel.YANDEX360, "chat-1");

    assertThatThrownBy(() -> store.save(key, state))
        .isInstanceOf(InvalidDataAccessApiUsageException.class)
        .hasRootCauseInstanceOf(IllegalArgumentException.class);
  }

  private DialogKey key(Channel channel, String userId) {
    return new DialogKey(channel, userId);
  }

  private DialogState state(Channel channel, String chatId) {
    return new DialogState(
        BriefField.PROJECT_NAME,
        Map.of(),
        0,
        Instant.parse("2026-12-01T10:00:00Z"),
        new Target(channel, chatId),
        DialogPhase.ASKING);
  }
}
