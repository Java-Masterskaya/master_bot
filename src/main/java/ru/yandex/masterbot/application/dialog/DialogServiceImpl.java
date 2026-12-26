package ru.yandex.masterbot.application.dialog;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.NonNull;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.yandex.masterbot.application.application.ApplicationService;
import ru.yandex.masterbot.application.channel.ChannelRegistry;
import ru.yandex.masterbot.application.evaluation.EvaluationApplicationService;
import ru.yandex.masterbot.application.intake.OutboxStore;
import ru.yandex.masterbot.config.AppProperties;
import ru.yandex.masterbot.domain.Application;
import ru.yandex.masterbot.domain.channel.Button;
import ru.yandex.masterbot.domain.channel.Channel;
import ru.yandex.masterbot.domain.channel.IncomingEvent;
import ru.yandex.masterbot.domain.channel.OutgoingMessage;
import ru.yandex.masterbot.domain.channel.Target;
import ru.yandex.masterbot.domain.dialog.BriefDialog;
import ru.yandex.masterbot.domain.dialog.DialogPhase;
import ru.yandex.masterbot.domain.dialog.DialogResult;
import ru.yandex.masterbot.domain.dialog.DialogState;
import ru.yandex.masterbot.domain.dialog.SubmitApplication;
import ru.yandex.masterbot.domain.requester.Requester;
import ru.yandex.masterbot.port.ApplicationQuery;
import ru.yandex.masterbot.port.MessengerCapabilities;

@Slf4j
@Service
public class DialogServiceImpl implements DialogService {

  private static final Duration DRAFT_TTL = Duration.ofHours(72);
  private static final int APPLICATIONS_LIMIT = 5;

  private static final String DIALOG_MESSAGE = "DIALOG_MESSAGE";

  private final EvaluationApplicationService evaluationApplicationService;
  private final DialogStateStore stateStore;
  private final BriefDialog briefDialog;
  private final ApplicationService applicationService;
  private final ApplicationQuery applicationQuery;
  private final OutboxStore outboxStore;
  private final Clock clock;
  private final ChannelRegistry channelRegistry;
  private final AppProperties appProperties;

  public DialogServiceImpl(
      ChannelRegistry channelRegistry,
      DialogStateStore stateStore,
      BriefDialog briefDialog,
      ApplicationService applicationService,
      EvaluationApplicationService evaluationApplicationService,
      AppProperties appProperties,
      ApplicationQuery applicationQuery,
      OutboxStore outboxStore,
      Clock clock) {

    this.stateStore = stateStore;
    this.briefDialog = briefDialog;
    this.applicationService = applicationService;
    this.evaluationApplicationService = evaluationApplicationService;
    this.appProperties = appProperties;
    this.applicationQuery = applicationQuery;
    this.outboxStore = outboxStore;
    this.clock = clock;
    this.channelRegistry = channelRegistry;
  }

  @Override
  @Transactional
  public void onEvent(@NonNull IncomingEvent event) {

    String userId = event.from() == null ? null : event.from().userId();

    if (userId == null || userId.isBlank() || "unknown".equalsIgnoreCase(userId.trim())) {
      log.warn(
          "Skipping incoming event without a valid author: channel={}, updateId={}",
          event.channel(),
          event.updateId());
      return;
    }

    Instant now = clock.instant();

    DialogKey key = new DialogKey(event.channel(), userId);
    Optional<DialogState> storedState = stateStore.find(key);

    if (storedState.isPresent() && isExpired(storedState.get(), now)) {
      stateStore.delete(key);
      storedState = Optional.empty();

      DialogResult result = briefDialog.start(target(event), now);
      sendMessages(event, result.outgoingMessages(), "expired");
      sendMessage(
          event,
          "Предыдущий черновик истёк из-за отсутствия активности. Начнём заполнение заново.",
          "expired-warning");
      stateStore.save(key, result.newState());
      return;
    }

    if (event instanceof IncomingEvent.Command command) {
      handleCommand(event, command, key, storedState, now);
      return;
    }

    if (storedState.isEmpty()) {
      DialogResult result = briefDialog.start(target(event), now);
      sendMessages(event, result.outgoingMessages(), "start");
      stateStore.save(key, result.newState());
      return;
    }

    if (event instanceof IncomingEvent.ButtonPress buttonPress
        && handleStartButton(event, buttonPress, key, storedState.get(), now)) {
      return;
    }

    processDialogEvent(event, key, storedState.get(), now);
  }

  private void handleCommand(
      IncomingEvent event,
      IncomingEvent.Command command,
      DialogKey key,
      Optional<DialogState> storedState,
      Instant now) {

    String name = command.name().toLowerCase(Locale.ROOT).replaceFirst("^/", "");

    switch (name) {
      case "start" -> handleStart(event, key, storedState, now);
      case "отмена", "cancel" -> cancel(event, key, storedState);
      case "статус", "status" -> showStatus(event);
      default -> sendMessage(event, "Неизвестная команда.", "unknown-command");
    }
  }

  private void handleStart(
      IncomingEvent event, DialogKey key, Optional<DialogState> storedState, Instant now) {

    if (storedState.isEmpty()) {
      DialogResult result = briefDialog.start(target(event), now);
      sendMessages(event, result.outgoingMessages(), "start");
      stateStore.save(key, result.newState());
      return;
    }

    DialogState state = storedState.get();

    List<List<Button>> buttons =
        List.of(
            List.of(
                new Button("continue", "Продолжить", payload(state)),
                new Button("restart", "Начать заново", payload(state))));

    sendMessage(
        event,
        "У вас уже есть незавершённый бриф. Продолжить заполнение или начать заново?",
        buttons,
        "start-active");
  }

  private boolean handleStartButton(
      IncomingEvent event,
      IncomingEvent.ButtonPress button,
      DialogKey key,
      DialogState state,
      Instant now) {

    if (!"continue".equals(button.actionId()) && !"restart".equals(button.actionId())) {
      return false;
    }

    if (!payload(state).equals(button.payload())) {
      sendMessage(event, "Черновик неактуален.", "stale-start-button");
      return true;
    }

    if ("restart".equals(button.actionId())) {
      stateStore.delete(key);
      DialogResult result = briefDialog.start(target(event), now);
      sendMessages(event, result.outgoingMessages(), "restart");
      stateStore.save(key, result.newState());
      return true;
    }

    DialogResult result = briefDialog.resume(state, now, capabilities(event.channel()));

    sendMessages(event, result.outgoingMessages(), "continue");
    stateStore.save(key, result.newState());
    return true;
  }

  private void cancel(IncomingEvent event, DialogKey key, Optional<DialogState> storedState) {

    if (storedState.isEmpty()) {
      sendMessage(event, "У вас нет активного черновика.", "cancel-empty");
      return;
    }

    stateStore.delete(key);
    sendMessage(event, "Заполнение брифа отменено.", "cancel");
  }

  private void showStatus(IncomingEvent event) {
    Requester requester = requester(event);

    List<Application> applications =
        applicationQuery.findRecentByRequester(requester, APPLICATIONS_LIMIT);

    if (applications.isEmpty()) {
      sendMessage(event, "У вас пока нет заявок.", "status-empty");
      return;
    }

    StringBuilder text = new StringBuilder("Ваши последние заявки:\n\n");

    for (Application application : applications) {
      text.append("Заявка №")
          .append(application.number())
          .append(" — ")
          .append(application.status())
          .append('\n');
    }

    sendMessage(event, text.toString(), "status");
  }

  private void processDialogEvent(
      IncomingEvent event, DialogKey key, DialogState state, Instant now) {

    DialogResult result = briefDialog.handle(state, event, now, capabilities(event.channel()));

    DialogState resultingState = result.newState();

    if (result.intent().isPresent()) {
      createApplication(event, result.intent().get());

      sendMessages(event, result.outgoingMessages(), "submitted");

      stateStore.delete(key);
      return;
    }

    sendMessages(event, result.outgoingMessages(), "event");

    if (resultingState.phase() == DialogPhase.CANCELLED
        || resultingState.phase() == DialogPhase.SUBMITTED) {
      stateStore.delete(key);
    } else {
      stateStore.save(key, resultingState);
    }
  }

  private Application createApplication(IncomingEvent event, SubmitApplication intent) {
    Application application =
        applicationService.create(intent.brief(), event.channel().name(), requester(event));

    if (appProperties.evaluation().enabled()) {
      evaluationApplicationService.restartEvaluation(application.id());
    }

    return application;
  }

  private void sendMessages(IncomingEvent event, List<OutgoingMessage> messages, String suffix) {
    for (int i = 0; i < messages.size(); i++) {
      OutgoingMessage message = messages.get(i);

      String idempotencyKey =
          "dialog:"
              + event.channel().name().toLowerCase(Locale.ROOT)
              + ":"
              + event.updateId()
              + ":"
              + suffix
              + ":"
              + i;

      outboxStore.save(
          DIALOG_MESSAGE,
          channelName(message.target().channel()),
          message.target().chatId(),
          message.text(),
          message.buttons(),
          idempotencyKey);
    }
  }

  private void sendMessage(IncomingEvent event, String text, String suffix) {
    sendMessage(event, text, List.of(), suffix);
  }

  private void sendMessage(
      IncomingEvent event, String text, List<List<Button>> buttons, String suffix) {

    outboxStore.save(
        DIALOG_MESSAGE,
        channelName(event.channel()),
        event.from().chatId(),
        text,
        buttons,
        "dialog:"
            + event.channel().name().toLowerCase(Locale.ROOT)
            + ":"
            + event.updateId()
            + ":"
            + suffix);
  }

  private boolean isExpired(DialogState state, Instant now) {
    return !now.isBefore(state.lastActivityAt().plus(DRAFT_TTL));
  }

  private static Requester requester(IncomingEvent event) {
    return new Requester(
        channelName(event.channel()),
        event.from().userId(),
        event.from().chatId(),
        event.from().displayName());
  }

  private static Target target(IncomingEvent event) {
    return new Target(event.channel(), event.from().chatId());
  }

  private static String channelName(Channel channel) {
    return channel.name().toLowerCase(Locale.ROOT);
  }

  private static String payload(DialogState state) {
    return "v" + state.draftVersion();
  }

  private MessengerCapabilities capabilities(Channel channel) {
    return channelRegistry.capabilities(channel);
  }
}
