package ru.yandex.masterbot.application.dialog;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import org.jspecify.annotations.NonNull;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.yandex.masterbot.application.application.ApplicationService;
import ru.yandex.masterbot.domain.channel.IncomingEvent;
import ru.yandex.masterbot.domain.channel.Target;
import ru.yandex.masterbot.domain.dialog.BriefDialog;
import ru.yandex.masterbot.domain.dialog.DialogResult;
import ru.yandex.masterbot.domain.dialog.DialogState;
import ru.yandex.masterbot.domain.dialog.MessengerCapabilities;
import ru.yandex.masterbot.domain.requester.Requester;

@Service
public class DialogServiceImpl implements DialogService {
  private final InboxStore inboxStore;
  private final DialogStateStore stateStore;
  private final OutboxWriter outboxWriter;
  private final ApplicationService applicationService;
  private final BriefDialog briefDialog;
  private final ObjectMapper objectMapper;

  public DialogServiceImpl(
      InboxStore inboxStore,
      DialogStateStore stateStore,
      OutboxWriter outboxWriter,
      ApplicationService applicationService,
      ObjectMapper objectMapper) {
    this.inboxStore = inboxStore;
    this.stateStore = stateStore;
    this.outboxWriter = outboxWriter;
    this.applicationService = applicationService;
    this.briefDialog = new BriefDialog();
    this.objectMapper = objectMapper;
  }

  @Override
  @Transactional
  public void onEvent(@NonNull IncomingEvent event) {
    String channelStr = event.channel().name();
    String chatId = event.from().chatId();
    String payloadJson = serializeEvent(event);

    boolean isNew = inboxStore.tryInsert(channelStr, event.updateId(), payloadJson);
    if (!isNew) {
      return;
    }

    Target target = new Target(event.channel(), chatId);
    DialogState state = stateStore.find(target).orElse(null);
    DialogResult result;
    MessengerCapabilities caps = new MessengerCapabilities(4096, true);

    if (state == null) {
      DialogState initialState = briefDialog.start(target, Instant.now()).newState();
      result = briefDialog.handle(initialState, event, Instant.now(), caps);
    } else {
      result = briefDialog.handle(state, event, Instant.now(), caps);
    }

    stateStore.save(result.newState());

    result.outgoingMessages().forEach(outboxWriter::write);

    result
        .intent()
        .ifPresent(intent -> {
          Requester requester =
              new Requester(channelStr, event.from().userId(), chatId, event.from().displayName());
          applicationService.create(intent.brief(), channelStr, requester);
        });
  }

  private String serializeEvent(IncomingEvent event) {
    try {
      return objectMapper.writeValueAsString(event);
    } catch (Exception e) {
      return "{}";
    }
  }
}
