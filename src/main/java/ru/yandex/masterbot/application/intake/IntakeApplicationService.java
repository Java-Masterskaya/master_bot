package ru.yandex.masterbot.application.intake;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import ru.yandex.masterbot.application.application.ApplicationService;
import ru.yandex.masterbot.application.evaluation.EvaluationApplicationService;
import ru.yandex.masterbot.domain.Application;
import ru.yandex.masterbot.domain.brief.Brief;
import ru.yandex.masterbot.domain.requester.Requester;

@Service
public class IntakeApplicationService {
  private static final Logger log = LoggerFactory.getLogger(IntakeApplicationService.class);
  private static final String SOURCE = "LANDING";

  private final EvaluationApplicationService evaluationApplicationService;
  private final ApplicationService applicationService;
  private final IntakeIdempotencyStore idempotencyStore;
  private final OutboxStore outboxStore;
  private final JsonHasher hasher;
  private final ObjectMapper objectMapper;
  private final TransactionTemplate txTemplate;
  private final String managersChatChannel;
  private final String managersChatRecipient;

  public IntakeApplicationService(
      ApplicationService applicationService,
      IntakeIdempotencyStore idempotencyStore,
      OutboxStore outboxStore,
      JsonHasher hasher,
      ObjectMapper objectMapper,
      PlatformTransactionManager txManager,
      EvaluationApplicationService evaluationApplicationService,
      @Value("${app.managers-chat.channel:}") String managersChatChannel,
      @Value("${app.managers-chat.chat-id:}") String managersChatRecipient) {
    this.applicationService = applicationService;
    this.idempotencyStore = idempotencyStore;
    this.outboxStore = outboxStore;
    this.hasher = hasher;
    this.objectMapper = objectMapper;
    this.txTemplate = new TransactionTemplate(txManager);
    this.evaluationApplicationService = evaluationApplicationService;
    this.managersChatChannel = managersChatChannel;
    this.managersChatRecipient = managersChatRecipient;
  }

  public record Result(Application application, boolean created) {}

  public Result accept(String idempotencyKey, JsonNode rawBody, Brief brief, Requester requester) {
    String hash = hasher.sha256Hex(rawBody);

    Optional<IntakeIdempotencyStore.Record> existing = idempotencyStore.findByKey(idempotencyKey);
    if (existing.isPresent()) {
      return handleExisting(idempotencyKey, hash, existing.get());
    }

    try {
      return txTemplate.execute(
          status -> createNew(idempotencyKey, hash, rawBody, brief, requester));
    } catch (IntakeIdempotencyStore.DuplicateKeyException race) {
      log.info("Idempotency race for key {}, re-reading", idempotencyKey);
      IntakeIdempotencyStore.Record record =
          idempotencyStore
              .findByKey(idempotencyKey)
              .orElseThrow(
                  () -> new IllegalStateException("DuplicateKeyException but record not found"));
      return handleExisting(idempotencyKey, hash, record);
    }
  }

  private Result handleExisting(String key, String hash, IntakeIdempotencyStore.Record record) {
    if (!record.requestHash().equals(hash)) {
      throw new IdempotencyConflictException(key);
    }
    Application application =
        applicationService
            .findById(record.applicationId())
            .orElseThrow(() -> new IllegalStateException("Application not found: " + key));
    return new Result(application, false);
  }

  private Result createNew(
      String key, String hash, JsonNode rawBody, Brief brief, Requester requester) {
    @SuppressWarnings("unchecked")
    Map<String, Object> rawPayload = objectMapper.convertValue(rawBody, Map.class);

    Application application = applicationService.create(brief, SOURCE, requester, rawPayload);

    evaluationApplicationService.restartEvaluation(application.id());

    idempotencyStore.save(key, hash, application.id());

    if (managersChatRecipient != null && !managersChatRecipient.isBlank()) {
      outboxStore.save(
          "APPLICATION_CREATED",
          managersChatChannel,
          managersChatRecipient,
          "Новая заявка №" + application.number(),
          "intake:" + application.id() + ":created");
    }

    return new Result(application, true);
  }
}
