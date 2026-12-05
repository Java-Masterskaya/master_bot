package ru.yandex.masterbot.adapter.persistence.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.hibernate.annotations.Generated;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.generator.EventType;
import org.hibernate.type.SqlTypes;
import ru.yandex.masterbot.domain.ApplicationStatus;
import ru.yandex.masterbot.domain.brief.Brief;
import ru.yandex.masterbot.domain.brief.BriefField;
import ru.yandex.masterbot.domain.requester.Requester;

/**
 * JPA-сущность заявки.
 *
 * <p>Соответствует таблице {@code applications} из миграции {@code V1__init_schema.sql}.
 *
 * <p>Содержит:
 *
 * <ul>
 *   <li>внутренний UUID и человекочитаемый номер заявки;
 *   <li>данные инициатора (канал, пользователь, чат, имя);
 *   <li>данные брифа (проект, организация, описание продукта, MVP, технологический стек, сроки,
 *       контакт);
 *   <li>исходный payload в формате JSONB;
 *   <li>бизнес-статус, версию для optimistic locking и временные метки.
 * </ul>
 *
 * <p>Поле {@code number} генерируется на стороне БД из {@code application_number_seq} и недоступно
 * для записи из приложения ({@code insertable = false, updatable = false}).
 */
@Entity
@Table(name = "applications")
public class ApplicationEntity {

  /** Внутренний UUID заявки. Первичный ключ. */
  @Id private UUID id;

  /**
   * Человекочитаемый порядковый номер заявки.
   *
   * <p>Генерируется БД из {@code application_number_seq} через {@code DEFAULT nextval(...)}.
   * Уникален ({@code UNIQUE}). Не вставляется и не обновляется приложением.
   */
  @Generated(event = EventType.INSERT)
  @Column(name = "number", nullable = false, unique = true, insertable = false, updatable = false)
  private Long number;

  /** Источник создания заявки (например, TELEMOST, LANDING). Обязательное поле. */
  @Column(name = "source", nullable = false, length = 50)
  private String source;

  /** Канал, через который обратился пользователь; может быть NULL. */
  @Column(name = "requester_channel", length = 50)
  private String requesterChannel;

  /** Идентификатор пользователя во внешней системе канала. */
  @Column(name = "requester_user_id")
  private String requesterUserId;

  /** Идентификатор чата или диалога во внешней системе; может отличаться от user_id. */
  @Column(name = "requester_chat_id")
  private String requesterChatId;

  /** Отображаемое имя пользователя; не является уникальным идентификатором. */
  @Column(name = "requester_name")
  private String requesterName;

  /** Название проекта: 3–200 символов. Обязательное поле. */
  @Column(name = "project_name", nullable = false, length = 200)
  private String projectName;

  /** Организация-заказчик: 2–200 символов. Обязательное поле. */
  @Column(name = "customer_organization", nullable = false, length = 200)
  private String customerOrganization;

  /** Описание продукта и решаемой задачи: 30–3000 символов. Обязательное поле. */
  @Column(name = "product_description", nullable = false, columnDefinition = "text")
  private String productDescription;

  /** Ожидаемый результат на выходе (MVP): 10–2000 символов. Обязательное поле. */
  @Column(name = "expected_result_mvp", nullable = false, columnDefinition = "text")
  private String expectedResultMvp;

  /**
   * Желаемый технологический стек и ограничения. Свободный текст, значение «нет» допустимо.
   * Обязательное поле, не может состоять только из пробелов.
   */
  @Column(name = "tech_stack_requirements", nullable = false, columnDefinition = "text")
  private String techStackRequirements;

  /** Сроки и дедлайны в свободной форме. Обязательное поле, непустое. */
  @Column(name = "deadline_text", nullable = false, columnDefinition = "text")
  private String deadlineText;

  /** Контакт заказчика: email, Telegram или телефон. Обязательное поле, непустое. */
  @Column(name = "customer_contact", nullable = false, columnDefinition = "text")
  private String customerContact;

  /**
   * Оригинальный payload, полученный от внешнего источника. Хранится в JSONB; по умолчанию — пустой
   * JSON-объект.
   */
  @JdbcTypeCode(SqlTypes.JSON)
  @Column(name = "raw_payload", nullable = false, columnDefinition = "jsonb")
  private Map<String, Object> rawPayload;

  /**
   * Текущий бизнес-статус заявки. Хранится строкой ({@code VARCHAR(50)}), значение по умолчанию —
   * {@code NEW}.
   */
  @Enumerated(EnumType.STRING)
  @Column(name = "status", nullable = false, length = 50)
  private ApplicationStatus status;

  /** Версия записи для optimistic locking. Не может быть отрицательной. */
  @Version
  @Column(name = "version", nullable = false)
  private long version;

  /** Время создания заявки. Устанавливается при вставке и не обновляется. */
  @Column(name = "created_at", nullable = false, updatable = false)
  private Instant createdAt;

  /**
   * Время последнего изменения заявки. Обновляется приложением (в т.ч. через {@link #onUpdate()}).
   */
  @Column(name = "updated_at", nullable = false)
  private Instant updatedAt;

  protected ApplicationEntity() {}

  /** Обновляет {@link #updatedAt} при каждом UPDATE. */
  @PreUpdate
  protected void onUpdate() {
    updatedAt = Instant.now();
  }

  public UUID getId() {
    return id;
  }

  public Long getNumber() {
    return number;
  }

  public String getSource() {
    return source;
  }

  public String getRequesterChannel() {
    return requesterChannel;
  }

  public String getRequesterUserId() {
    return requesterUserId;
  }

  public String getRequesterChatId() {
    return requesterChatId;
  }

  public String getRequesterName() {
    return requesterName;
  }

  public String getProjectName() {
    return projectName;
  }

  public String getCustomerOrganization() {
    return customerOrganization;
  }

  public String getProductDescription() {
    return productDescription;
  }

  public String getExpectedResultMvp() {
    return expectedResultMvp;
  }

  public String getTechStackRequirements() {
    return techStackRequirements;
  }

  public String getDeadlineText() {
    return deadlineText;
  }

  public String getCustomerContact() {
    return customerContact;
  }

  public Map<String, Object> getRawPayload() {
    return rawPayload;
  }

  public ApplicationStatus getStatus() {
    return status;
  }

  public long getVersion() {
    return version;
  }

  public Instant getCreatedAt() {
    return createdAt;
  }

  public Instant getUpdatedAt() {
    return updatedAt;
  }

  /**
   * Создаёт новую заявку.
   *
   * <p>Поля брифа заполняются из {@code brief.answers()} по ключам {@link BriefField}: {@code
   * PROJECT_NAME}, {@code CUSTOMER_ORGANIZATION}, {@code PRODUCT_DESCRIPTION}, {@code
   * MVP_DESCRIPTION}, {@code TECH_STACK_REQUIREMENTS}, {@code DEADLINE}, {@code CUSTOMER_CONTACT}.
   *
   * <p>Статус инициализируется как {@link ApplicationStatus#NEW}, {@code createdAt} и {@code
   * updatedAt} выставляются в переданное время, {@code rawPayload} по умолчанию — пустой
   * JSON-объект.
   *
   * @param id внутренний UUID заявки (не {@code null})
   * @param source источник создания заявки (не {@code null})
   * @param brief ответы брифа; может быть {@code null}
   * @param requester данные инициатора; может быть {@code null}
   * @param rawPayload исходный payload; может быть {@code null}
   * @param createdAt время создания (не {@code null})
   * @return новая сущность заявки
   */
  public static ApplicationEntity create(
      UUID id,
      String source,
      Brief brief,
      Requester requester,
      Map<String, Object> rawPayload,
      Instant createdAt) {

    ApplicationEntity entity = new ApplicationEntity();

    entity.id = Objects.requireNonNull(id);
    entity.source = Objects.requireNonNull(source);

    if (brief != null) {
      entity.projectName = brief.answers().get(BriefField.PROJECT_NAME);
      entity.customerOrganization = brief.answers().get(BriefField.CUSTOMER_ORGANIZATION);
      entity.productDescription = brief.answers().get(BriefField.PRODUCT_DESCRIPTION);
      entity.expectedResultMvp = brief.answers().get(BriefField.EXPECTED_RESULT_MVP);
      entity.techStackRequirements = brief.answers().get(BriefField.TECH_STACK_REQUIREMENTS);
      entity.deadlineText = brief.answers().get(BriefField.DEADLINE_TEXT);
      entity.customerContact = brief.answers().get(BriefField.CUSTOMER_CONTACT);
    }

    if (requester != null) {
      entity.requesterChannel = requester.channel();
      entity.requesterUserId = requester.userId();
      entity.requesterChatId = requester.chatId();
      entity.requesterName = requester.name();
    }

    entity.rawPayload = rawPayload == null ? Map.of() : new HashMap<>(rawPayload);
    entity.status = ApplicationStatus.NEW;
    entity.createdAt = Objects.requireNonNull(createdAt);
    entity.updatedAt = createdAt;

    return entity;
  }

  /**
   * Меняет бизнес-статус заявки и обновляет {@code updatedAt}.
   *
   * @param target новый статус (не {@code null})
   * @param updatedAt время изменения (не {@code null})
   */
  public void changeStatus(ApplicationStatus target, Instant updatedAt) {
    this.status = Objects.requireNonNull(target);
    this.updatedAt = Objects.requireNonNull(updatedAt);
  }
}
