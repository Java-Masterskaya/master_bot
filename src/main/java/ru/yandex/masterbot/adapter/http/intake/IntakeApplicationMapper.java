package ru.yandex.masterbot.adapter.http.intake;

import java.util.EnumMap;
import java.util.Map;
import org.jspecify.annotations.NonNull;
import org.springframework.stereotype.Component;
import ru.yandex.masterbot.adapter.http.intake.dto.IntakeApplicationRequest;
import ru.yandex.masterbot.domain.brief.Brief;
import ru.yandex.masterbot.domain.brief.BriefField;
import ru.yandex.masterbot.domain.requester.Requester;

@Component
public class IntakeApplicationMapper {

  /**
   * Собирает валидный доменный бриф из HTTP-запроса.
   *
   * <p>Конструктор {@link Brief} проверит каждое поле через {@link BriefField#isValid}; при
   * невалидном значении бросит {@link IllegalArgumentException}. Это ловит {@code IntakeController}
   * (или {@code @RestControllerAdvice}) и возвращает 422.
   */
  public Brief toBrief(@NonNull IntakeApplicationRequest request) {
    Map<BriefField, String> answers = new EnumMap<>(BriefField.class);
    answers.put(BriefField.PROJECT_NAME, request.getProjectName());
    answers.put(BriefField.CUSTOMER_ORGANIZATION, request.getCustomerOrganization());
    answers.put(BriefField.PRODUCT_DESCRIPTION, request.getProductDescription());
    answers.put(BriefField.EXPECTED_RESULT_MVP, request.getExpectedResultMvp());
    answers.put(BriefField.TECH_STACK_REQUIREMENTS, request.getTechStackRequirements());
    answers.put(BriefField.DEADLINE_TEXT, request.getDeadlineText());
    answers.put(BriefField.CUSTOMER_CONTACT, request.getCustomerContact());
    return new Brief(answers);
  }

  public Requester toRequester(IntakeApplicationRequest request) {
    return new Requester("LANDING", null, null, request.getCustomerOrganization());
  }
}
