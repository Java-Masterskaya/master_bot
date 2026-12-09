package ru.yandex.masterbot.adapter.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.util.Map;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.PlatformTransactionManager;
import ru.yandex.masterbot.adapter.persistence.entity.ButtonPayloadEntity;
import ru.yandex.masterbot.adapter.persistence.repository.ButtonPayloadJpaRepository;
import ru.yandex.masterbot.domain.channel.Channel;
import ru.yandex.masterbot.domain.channel.Target;

class ButtonPayloadStoreAdapterTest {
  private final ButtonPayloadJpaRepository repository = mock(ButtonPayloadJpaRepository.class);
  private final PlatformTransactionManager transactionManager =
      mock(PlatformTransactionManager.class);
  private final ButtonPayloadStoreAdapter store =
      new ButtonPayloadStoreAdapter(repository, transactionManager);

  @ParameterizedTest(name = "{index}: поле {0}")
  @MethodSource("invalidStrings")
  void rejectsJsonbIncompatibleStringsBeforeJpa(int field, String invalid) {
    String[] values = {"chat", "action", "payload"};
    values[field] = invalid;

    assertThatIllegalArgumentException()
        .isThrownBy(() -> store.save(new Target(Channel.TELEGRAM, values[0]), values[1], values[2]))
        .withMessage("Строка кнопки несовместима с PostgreSQL JSONB")
        .withNoCause();
    verifyNoInteractions(repository, transactionManager);
  }

  @Test
  void preservesCompatibleStringsWithoutNormalization() {
    String original = "тайна 🚀\n\t\\u0000\" é";
    store.save(new Target(Channel.TELEGRAM, original), original, original);

    ArgumentCaptor<ButtonPayloadEntity> entity = ArgumentCaptor.forClass(ButtonPayloadEntity.class);
    verify(repository).saveAndFlush(entity.capture());
    assertThat(entity.getValue().getPayload())
        .isEqualTo(Map.of("chatId", original, "actionId", original, "payload", original));
  }

  private static Stream<Arguments> invalidStrings() {
    return IntStream.range(0, 3)
        .boxed()
        .flatMap(field ->
            Stream.of(
                    "secret\0value",
                    "secret" + (char) 0xd800,
                    "secret" + (char) 0xdc00,
                    "secret" + (char) 0xd800 + "x")
                .map(value -> Arguments.of(field, value)));
  }
}
