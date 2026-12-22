package ru.yandex.masterbot.application.intake;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import ru.yandex.masterbot.application.application.ApplicationService;
import ru.yandex.masterbot.application.evaluation.EvaluationApplicationService;
import ru.yandex.masterbot.config.AppProperties;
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
  private final AppProperties appProperties;
  private final JsonHasher hasher;
  private final ObjectMapper objectMapper;
  private final TransactionTemplate txTemplate;

  public IntakeApplicationService(
      ApplicationService applicationService,
      IntakeIdempotencyStore idempotencyStore,
      JsonHasher hasher,
      ObjectMapper objectMapper,
      PlatformTransactionManager txManager,
      EvaluationApplicationService evaluationApplicationService,
      AppProperties appProperties) {
    this.applicationService = applicationService;
    this.idempotencyStore = idempotencyStore;
    this.hasher = hasher;
    this.objectMapper = objectMapper;
    this.txTemplate = new TransactionTemplate(txManager);
    this.evaluationApplicationService = evaluationApplicationService;
    this.appProperties = appProperties;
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

    if (appProperties.evaluation().enabled()) {
      evaluationApplicationService.restartEvaluation(application.id());
    }

    idempotencyStore.save(key, hash, application.id());

    return new Result(application, true);
  }
}
