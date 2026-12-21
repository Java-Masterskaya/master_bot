package ru.yandex.masterbot.application.dialog;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import ru.yandex.masterbot.application.application.ApplicationService;
import ru.yandex.masterbot.application.channel.ChannelRegistry;
import ru.yandex.masterbot.application.evaluation.EvaluationApplicationService;
import ru.yandex.masterbot.application.intake.OutboxStore;
import ru.yandex.masterbot.domain.Application;
import ru.yandex.masterbot.domain.brief.BriefField;
import ru.yandex.masterbot.domain.channel.Channel;
import ru.yandex.masterbot.domain.channel.ChannelUserRef;
import ru.yandex.masterbot.domain.channel.IncomingEvent;
import ru.yandex.masterbot.domain.channel.Target;
import ru.yandex.masterbot.domain.dialog.BriefDialog;
import ru.yandex.masterbot.domain.dialog.DialogPhase;
import ru.yandex.masterbot.domain.dialog.DialogState;
import ru.yandex.masterbot.port.ApplicationQuery;
import ru.yandex.masterbot.port.MessengerCapabilities;

@ExtendWith(MockitoExtension.class)
class DialogServiceImplTest {

  @Mock private EvaluationApplicationService evaluationApplicationService;
  private final ChannelRegistry channelRegistry = mock(ChannelRegistry.class);

  private static final Instant NOW = Instant.parse("2026-12-07T12:00:00Z");
  private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

  private static final Channel CHANNEL = Channel.TELEGRAM;
  private static final String USER_ID = "user-1";
  private static final String CHAT_ID = "chat-1";

  private static final ChannelUserRef USER =
      new ChannelUserRef(CHANNEL, USER_ID, CHAT_ID, "Test User");

  private static final Target TARGET = new Target(CHANNEL, CHAT_ID);
  private static final DialogKey KEY = new DialogKey(CHANNEL, USER_ID);

  private static final MessengerCapabilities TEST_CAPABILITIES =
      new MessengerCapabilities() {
        @Override
        public int maxTextLength() {
          return 4096;
        }

        @Override
        public boolean supportsButtons() {
          return true;
        }

        @Override
        public boolean supportsIdempotency() {
          return false;
        }
      };

  @Mock private DialogStateStore stateStore;
  @Mock private ApplicationService applicationService;
  @Mock private ApplicationQuery applicationQuery;
  @Mock private OutboxStore outboxStore;

  private BriefDialog briefDialog;
  private DialogServiceImpl service;

  @BeforeEach
  void setUp() {
    briefDialog = new BriefDialog();

    when(channelRegistry.capabilities(CHANNEL)).thenReturn(TEST_CAPABILITIES);

    service =
        new DialogServiceImpl(
            channelRegistry,
            stateStore,
            briefDialog,
            applicationService,
            evaluationApplicationService,
            applicationQuery,
            outboxStore,
            CLOCK,
            "yandex360",
            "managers-chat-1");
  }

  @Test
  void startsNewDialogAndSavesInitialState() {

    when(stateStore.find(KEY)).thenReturn(Optional.empty());

    service.onEvent(text("update-1", "Привет"));

    ArgumentCaptor<DialogState> stateCaptor = ArgumentCaptor.forClass(DialogState.class);

    verify(stateStore).save(eq(KEY), stateCaptor.capture());

    DialogState savedState = stateCaptor.getValue();

    assertEquals(BriefField.PROJECT_NAME, savedState.currentField());
    assertEquals(DialogPhase.ASKING, savedState.phase());
    assertEquals(NOW, savedState.lastActivityAt());

    verify(outboxStore, times(2))
        .save(
            eq("DIALOG_MESSAGE"), eq("telegram"), eq(CHAT_ID), anyString(), anyList(), anyString());
  }

  @Test
  void expiresDraftAfterExactly72HoursAndStartsAgain() {
    DialogState expiredState =
        new DialogState(
            BriefField.PROJECT_NAME,
            Map.of(),
            0,
            NOW.minus(Duration.ofHours(72)),
            TARGET,
            DialogPhase.ASKING);

    when(stateStore.find(KEY)).thenReturn(Optional.of(expiredState));

    service.onEvent(text("update-expired", "Привет"));

    verify(stateStore).delete(KEY);

    ArgumentCaptor<DialogState> stateCaptor = ArgumentCaptor.forClass(DialogState.class);
    verify(stateStore).save(eq(KEY), stateCaptor.capture());

    assertEquals(DialogPhase.ASKING, stateCaptor.getValue().phase());
    assertEquals(NOW, stateCaptor.getValue().lastActivityAt());

    ArgumentCaptor<String> messageCaptor = ArgumentCaptor.forClass(String.class);

    verify(outboxStore, times(3))
        .save(
            eq("DIALOG_MESSAGE"),
            eq("telegram"),
            eq(CHAT_ID),
            messageCaptor.capture(),
            anyList(),
            anyString());

    assertTrue(
        messageCaptor.getAllValues().stream().anyMatch(message -> message.contains("истёк")));
  }

  @Test
  void doesNotExpireDraftBefore72Hours() {
    DialogState activeState =
        new DialogState(
            BriefField.PROJECT_NAME,
            Map.of(),
            0,
            NOW.minus(Duration.ofHours(72)).plusNanos(1),
            TARGET,
            DialogPhase.ASKING);

    when(stateStore.find(KEY)).thenReturn(Optional.of(activeState));

    service.onEvent(text("update-active", "CRM"));

    verify(stateStore, never()).delete(KEY);
    verify(stateStore).save(eq(KEY), any(DialogState.class));
  }

  @Test
  void cancelsExistingDraft() {
    DialogState activeState =
        new DialogState(BriefField.PROJECT_NAME, Map.of(), 0, NOW, TARGET, DialogPhase.ASKING);

    when(stateStore.find(KEY)).thenReturn(Optional.of(activeState));

    service.onEvent(command("update-cancel", "отмена"));

    verify(stateStore).delete(KEY);
    verify(stateStore, never()).save(eq(KEY), any(DialogState.class));

    verify(outboxStore)
        .save(
            eq("DIALOG_MESSAGE"),
            eq("telegram"),
            eq(CHAT_ID),
            eq("Заполнение брифа отменено."),
            anyList(),
            anyString());
  }

  @Test
  void reportsWhenThereIsNoActiveDraftToCancel() {

    when(stateStore.find(KEY)).thenReturn(Optional.empty());

    service.onEvent(command("update-cancel-empty", "cancel"));

    verify(stateStore, never()).delete(KEY);

    verify(outboxStore)
        .save(
            eq("DIALOG_MESSAGE"),
            eq("telegram"),
            eq(CHAT_ID),
            eq("У вас нет активного черновика."),
            anyList(),
            anyString());
  }

  @Test
  void showsMessageWhenUserHasNoApplications() {
    when(applicationQuery.findRecentByRequester(any(), eq(5))).thenReturn(List.of());

    service.onEvent(command("update-status", "статус"));

    verify(applicationQuery)
        .findRecentByRequester(
            eq(
                new ru.yandex.masterbot.domain.requester.Requester(
                    "telegram", USER_ID, CHAT_ID, "Test User")),
            eq(5));

    verify(outboxStore)
        .save(
            eq("DIALOG_MESSAGE"),
            eq("telegram"),
            eq(CHAT_ID),
            eq("У вас пока нет заявок."),
            anyList(),
            anyString());
  }

  @Test
  void submitsApplicationAndNotifiesManagers() {
    DialogState reviewState = completedReviewState();

    when(stateStore.find(KEY)).thenReturn(Optional.of(reviewState));

    Application application = Application.create(UUID.randomUUID(), 42, "DIALOG");

    when(applicationService.create(any(), eq("DIALOG"), any())).thenReturn(application);

    service.onEvent(button("update-submit", "submit", "v7"));

    verify(applicationService)
        .create(
            any(),
            eq("DIALOG"),
            eq(
                new ru.yandex.masterbot.domain.requester.Requester(
                    "telegram", USER_ID, CHAT_ID, "Test User")));

    verify(stateStore).delete(KEY);

    verify(outboxStore)
        .save(
            eq("APPLICATION_CREATED"),
            eq("yandex360"),
            eq("managers-chat-1"),
            eq("Новая заявка №42"),
            anyString());

    ArgumentCaptor<String> responseCaptor = ArgumentCaptor.forClass(String.class);

    verify(outboxStore)
        .save(
            eq("DIALOG_MESSAGE"),
            eq("telegram"),
            eq(CHAT_ID),
            responseCaptor.capture(),
            anyList(),
            anyString());

    verify(evaluationApplicationService).restartEvaluation(application.id());

    assertTrue(responseCaptor.getValue().contains("№42"));
  }

  @Test
  void doesNotNotifyManagersWhenManagerChatIsNotConfigured() {
    DialogServiceImpl serviceWithoutManagers =
        new DialogServiceImpl(
            channelRegistry,
            stateStore,
            briefDialog,
            applicationService,
            evaluationApplicationService,
            applicationQuery,
            outboxStore,
            CLOCK,
            "yandex360",
            "");

    DialogState reviewState = completedReviewState();
    when(stateStore.find(KEY)).thenReturn(Optional.of(reviewState));

    Application application = Application.create(UUID.randomUUID(), 43, "DIALOG");
    when(applicationService.create(any(), eq("DIALOG"), any())).thenReturn(application);

    serviceWithoutManagers.onEvent(button("update-submit-no-manager", "submit", "v7"));

    verify(outboxStore, never())
        .save(eq("APPLICATION_CREATED"), anyString(), anyString(), anyString(), anyString());
  }

  @Test
  void skipsEventWithoutKnownAuthor() {
    ChannelUserRef unknownUser = new ChannelUserRef(CHANNEL, "unknown", CHAT_ID, "Unknown");

    IncomingEvent.Unsupported event =
        new IncomingEvent.Unsupported(CHANNEL, "update-unknown", unknownUser, "sticker");

    service.onEvent(event);

    verifyNoInteractions(
        stateStore,
        applicationService,
        evaluationApplicationService,
        applicationQuery,
        outboxStore);
  }

  private DialogState completedReviewState() {
    List<String> answers =
        List.of(
            "Отчёты",
            "Команда",
            "Сервис для сбора и анализа отчётов по проектам.",
            "Панель с отчётами",
            "Java, Spring Boot",
            "Один месяц",
            "user@example.org");

    DialogState state = briefDialog.start(TARGET, NOW).newState();

    for (int i = 0; i < answers.size(); i++) {
      state =
          briefDialog
              .handle(
                  state,
                  text("answer-" + i, answers.get(i)),
                  NOW.plusSeconds(i + 1),
                  TEST_CAPABILITIES)
              .newState();
    }

    assertEquals(DialogPhase.REVIEW, state.phase());
    assertEquals(7, state.draftVersion());

    return state;
  }

  private static IncomingEvent.Text text(String updateId, String value) {
    return new IncomingEvent.Text(CHANNEL, updateId, USER, value);
  }

  private static IncomingEvent.Command command(String updateId, String name) {
    return new IncomingEvent.Command(CHANNEL, updateId, USER, name, List.of());
  }

  private static IncomingEvent.ButtonPress button(
      String updateId, String actionId, String payload) {
    return new IncomingEvent.ButtonPress(CHANNEL, updateId, USER, actionId, payload);
  }
}
