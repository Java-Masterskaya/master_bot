package ru.yandex.masterbot.adapter.http.intake.dto;

import com.fasterxml.jackson.annotation.JsonAnyGetter;
import com.fasterxml.jackson.annotation.JsonAnySetter;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.LinkedHashMap;
import java.util.Map;
import ru.yandex.masterbot.adapter.http.intake.validation.BriefAnswer;
import ru.yandex.masterbot.domain.brief.BriefField;

/** Данные заявки, поступившей через публичную intake-форму. */
@Schema(description = "Данные новой заявки из лендинг-формы")
public class IntakeApplicationRequest {
  @BriefAnswer(BriefField.PROJECT_NAME)
  @Schema(
      description = "Название проекта",
      example = "CRM для отдела продаж",
      minLength = 3,
      maxLength = 200,
      requiredMode = Schema.RequiredMode.REQUIRED)
  String projectName;

  @BriefAnswer(BriefField.CUSTOMER_ORGANIZATION)
  @Schema(
      description = "Организация-заказчик",
      example = "ООО Ромашка",
      minLength = 2,
      maxLength = 200,
      requiredMode = Schema.RequiredMode.REQUIRED)
  String customerOrganization;

  @BriefAnswer(BriefField.PRODUCT_DESCRIPTION)
  @Schema(
      description = "Описание проекта",
      example = "Необходимо разработать CRM-систему для автоматизации работы отдела продаж.",
      minLength = 30,
      maxLength = 3000,
      requiredMode = Schema.RequiredMode.REQUIRED)
  String productDescription;

  @BriefAnswer(BriefField.EXPECTED_RESULT_MVP)
  @Schema(
      description = "Ожидаемый результат проекта",
      example = "Автоматизация обработки заявок",
      minLength = 10,
      maxLength = 2000,
      requiredMode = Schema.RequiredMode.REQUIRED)
  String expectedResultMvp;

  @BriefAnswer(BriefField.TECH_STACK_REQUIREMENTS)
  @Schema(
      description = "Технологический стек и ограничения; если их нет — «нет»",
      example = "Java, Spring Boot, PostgreSQL",
      requiredMode = Schema.RequiredMode.REQUIRED)
  String techStackRequirements;

  @BriefAnswer(BriefField.DEADLINE_TEXT)
  @Schema(
      description = "Желаемые сроки реализации",
      example = "3 месяца",
      requiredMode = Schema.RequiredMode.REQUIRED)
  String deadlineText;

  @BriefAnswer(BriefField.CUSTOMER_CONTACT)
  @Schema(
      description = "Контакт для обратной связи",
      example = "manager@example.com",
      requiredMode = Schema.RequiredMode.REQUIRED)
  String customerContact;

  private final Map<String, Object> extra = new LinkedHashMap<>();

  @JsonAnySetter
  public void setExtra(String name, Object value) {
    extra.put(name, value);
  }

  @JsonAnyGetter
  @Schema(hidden = true)
  public Map<String, Object> getExtra() {
    return extra;
  }

  public String getProjectName() {
    return projectName;
  }

  public void setProjectName(String projectName) {
    this.projectName = projectName;
  }

  public String getCustomerOrganization() {
    return customerOrganization;
  }

  public void setCustomerOrganization(String customerOrganization) {
    this.customerOrganization = customerOrganization;
  }

  public String getProductDescription() {
    return productDescription;
  }

  public void setProductDescription(String productDescription) {
    this.productDescription = productDescription;
  }

  public String getExpectedResultMvp() {
    return expectedResultMvp;
  }

  public void setExpectedResultMvp(String expectedResultMvp) {
    this.expectedResultMvp = expectedResultMvp;
  }

  public String getTechStackRequirements() {
    return techStackRequirements;
  }

  public void setTechStackRequirements(String techStackRequirements) {
    this.techStackRequirements = techStackRequirements;
  }

  public String getDeadlineText() {
    return deadlineText;
  }

  public void setDeadlineText(String deadlineText) {
    this.deadlineText = deadlineText;
  }

  public String getCustomerContact() {
    return customerContact;
  }

  public void setCustomerContact(String customerContact) {
    this.customerContact = customerContact;
  }
}
