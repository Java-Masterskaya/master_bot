package ru.yandex.masterbot.adapter.http.intake.dto;

import com.fasterxml.jackson.annotation.JsonAnyGetter;
import com.fasterxml.jackson.annotation.JsonAnySetter;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.LinkedHashMap;
import java.util.Map;

/** Данные заявки, поступившей через публичную intake-форму. */
@Schema(description = "Данные новой заявки из лендинг-формы")
public class IntakeApplicationRequest {
  @Size(min = 3, max = 200, message = "Название должно содержать от 3 до 200 символов")
  @Schema(description = "Название проекта", example = "CRM для отдела продаж")
  String projectName;

  @Size(min = 2, max = 200, message = "Название заказчика должно содержать от 2 до 200 символов")
  @Schema(description = "Организация-заказчик", example = "ООО Ромашка")
  String customerOrganization;

  @NotBlank(message = "Описание обязательно")
  @Size(min = 30, max = 3000, message = "Описание должно содержать от 30 до 3000 символов")
  @Schema(
      description = "Описание проекта, не менее 30 символов",
      example = "Необходимо разработать CRM-систему для автоматизации работы отдела продаж.",
      requiredMode = Schema.RequiredMode.REQUIRED)
  String productDescription;

  @Size(
      min = 10,
      max = 2000,
      message = "Ожидаемый результат должен содержать от 10 до 2000 символов")
  @Schema(description = "Ожидаемый результат проекта", example = "Автоматизация обработки заявок")
  String expectedResultMvp;

  @Schema(description = "Технологический стек", example = "Java, Spring Boot, PostgreSQL")
  String techStackRequirements;

  @Schema(description = "Желаемые сроки реализации", example = "3 месяца")
  String deadlineText;

  @NotBlank(message = "Контакт заказчика обязателен")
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
