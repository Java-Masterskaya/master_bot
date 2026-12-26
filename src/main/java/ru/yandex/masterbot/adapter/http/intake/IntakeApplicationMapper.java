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

  /** Собирает бриф из запроса, прошедшего проверку; пробелы по краям убирает, как бот. */
  public Brief toBrief(@NonNull IntakeApplicationRequest request) {
    Map<BriefField, String> answers = new EnumMap<>(BriefField.class);
    answers.put(BriefField.PROJECT_NAME, request.getProjectName().trim());
    answers.put(BriefField.CUSTOMER_ORGANIZATION, request.getCustomerOrganization().trim());
    answers.put(BriefField.PRODUCT_DESCRIPTION, request.getProductDescription().trim());
    answers.put(BriefField.EXPECTED_RESULT_MVP, request.getExpectedResultMvp().trim());
    answers.put(BriefField.TECH_STACK_REQUIREMENTS, request.getTechStackRequirements().trim());
    answers.put(BriefField.DEADLINE_TEXT, request.getDeadlineText().trim());
    answers.put(BriefField.CUSTOMER_CONTACT, request.getCustomerContact().trim());
    return new Brief(answers);
  }

  public Requester toRequester(IntakeApplicationRequest request) {
    return new Requester("LANDING", null, null, request.getCustomerOrganization().trim());
  }
}
