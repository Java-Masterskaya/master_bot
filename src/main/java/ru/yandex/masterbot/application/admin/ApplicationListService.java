package ru.yandex.masterbot.application.admin;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Service;
import ru.yandex.masterbot.domain.ApplicationStatus;
import ru.yandex.masterbot.port.ApplicationListQuery;
import ru.yandex.masterbot.port.ApplicationListQuery.Filter;
import ru.yandex.masterbot.port.ApplicationListQuery.Item;

/** Формирует страницы административного списка заявок. */
@Service
public class ApplicationListService {

  private static final int DEFAULT_LIMIT = 20;
  private static final int MAX_LIMIT = 100;
  private static final int CURSOR_VERSION = 1;

  private final ApplicationListQuery query;

  public ApplicationListService(ApplicationListQuery query) {
    this.query = query;
  }

  public Page list(
      String status,
      String source,
      String recommendation,
      Instant createdFrom,
      Instant createdTo,
      String q,
      String encodedCursor,
      Integer requestedLimit) {

    int limit = requestedLimit == null ? DEFAULT_LIMIT : requestedLimit;
    if (limit < 1 || limit > MAX_LIMIT) {
      throw new InvalidApplicationListRequestException(
          "Параметр limit должен находиться в диапазоне от 1 до 100");
    }

    Filter filter = normalizeFilter(status, source, recommendation, createdFrom, createdTo, q);

    Position position =
        encodedCursor == null || encodedCursor.isBlank()
            ? null
            : decodeCursor(encodedCursor, filter);

    List<Item> fetched =
        query.find(
            filter,
            position == null ? null : position.createdAt(),
            position == null ? null : position.id(),
            limit + 1);

    boolean hasNext = fetched.size() > limit;
    List<Item> pageItems = new ArrayList<>(fetched.subList(0, Math.min(fetched.size(), limit)));

    String nextCursor = null;
    if (hasNext && !pageItems.isEmpty()) {
      Item last = pageItems.get(pageItems.size() - 1);
      nextCursor = encodeCursor(last.createdAt(), last.id(), filter);
    }

    return new Page(pageItems, nextCursor);
  }

  private Filter normalizeFilter(
      String status,
      String source,
      String recommendation,
      Instant createdFrom,
      Instant createdTo,
      String q) {

    String normalizedStatus = normalizeUpper(status);
    if (normalizedStatus != null) {
      try {
        ApplicationStatus.valueOf(normalizedStatus);
      } catch (IllegalArgumentException exception) {
        throw new InvalidApplicationListRequestException("Неизвестный статус заявки: " + status);
      }
    }

    String normalizedSource = normalizeUpper(source);
    String normalizedRecommendation = normalizeLower(recommendation);

    if (normalizedRecommendation != null
        && !List.of("accept", "reject", "clarify", "simplify", "expertise")
            .contains(normalizedRecommendation)) {
      throw new InvalidApplicationListRequestException(
          "Неизвестная рекомендация: " + recommendation);
    }

    if (createdFrom != null && createdTo != null && createdFrom.isAfter(createdTo)) {
      throw new InvalidApplicationListRequestException("createdFrom не может быть позже createdTo");
    }

    return new Filter(
        normalizedStatus,
        normalizedSource,
        normalizedRecommendation,
        createdFrom,
        createdTo,
        normalize(q));
  }

  private String encodeCursor(Instant createdAt, UUID id, Filter filter) {
    String payload = CURSOR_VERSION + "|" + createdAt + "|" + id + "|" + filterFingerprint(filter);

    return Base64.getUrlEncoder()
        .withoutPadding()
        .encodeToString(payload.getBytes(StandardCharsets.UTF_8));
  }

  private Position decodeCursor(String encoded, Filter filter) {
    try {
      String decoded = new String(Base64.getUrlDecoder().decode(encoded), StandardCharsets.UTF_8);
      String[] parts = decoded.split("\\|", -1);

      if (parts.length != 4 || Integer.parseInt(parts[0]) != CURSOR_VERSION) {
        throw new IllegalArgumentException("Unsupported cursor format");
      }

      Instant createdAt = Instant.parse(parts[1]);
      UUID id = UUID.fromString(parts[2]);
      String expectedFingerprint = filterFingerprint(filter);

      if (!MessageDigest.isEqual(
          expectedFingerprint.getBytes(StandardCharsets.UTF_8),
          parts[3].getBytes(StandardCharsets.UTF_8))) {
        throw new InvalidApplicationListRequestException(
            "Курсор не соответствует переданным фильтрам");
      }

      return new Position(createdAt, id);
    } catch (InvalidApplicationListRequestException exception) {
      throw exception;
    } catch (RuntimeException exception) {
      throw new InvalidApplicationListRequestException("Некорректный курсор пагинации", exception);
    }
  }

  private String filterFingerprint(Filter filter) {
    String canonical =
        String.join(
            "\n",
            Objects.toString(filter.status(), ""),
            Objects.toString(filter.source(), ""),
            Objects.toString(filter.recommendation(), ""),
            Objects.toString(filter.createdFrom(), ""),
            Objects.toString(filter.createdTo(), ""),
            Objects.toString(filter.query(), ""));

    try {
      byte[] digest =
          MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8));
      return HexFormat.of().formatHex(digest);
    } catch (NoSuchAlgorithmException exception) {
      throw new IllegalStateException("SHA-256 is not available", exception);
    }
  }

  private String normalize(String value) {
    if (value == null || value.isBlank()) {
      return null;
    }
    return value.trim();
  }

  private String normalizeUpper(String value) {
    String normalized = normalize(value);
    return normalized == null ? null : normalized.toUpperCase(java.util.Locale.ROOT);
  }

  private String normalizeLower(String value) {
    String normalized = normalize(value);
    return normalized == null ? null : normalized.toLowerCase(java.util.Locale.ROOT);
  }

  public record Page(List<Item> items, String nextCursor) {}

  private record Position(Instant createdAt, UUID id) {}
}
