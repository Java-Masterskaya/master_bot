package ru.yandex.masterbot.adapter.http.intake;

import org.springframework.stereotype.Component;
import ru.yandex.masterbot.adapter.http.intake.dto.IntakeApplicationRequest;
import ru.yandex.masterbot.application.Brief;
import ru.yandex.masterbot.application.Requester;

@Component
public class IntakeApplicationMapper {
  public Brief toBrief(IntakeApplicationRequest request) {
    return new Brief(
        request.getTitle(),
        request.getCustomer(),
        request.getExpectedResult(),
        request.getDescription(),
        request.getStack(),
        null,
        request.getDeadlines());
  }

  public Requester toRequester(IntakeApplicationRequest request) {
    return new Requester("LANDING", null, null, request.getCustomer());
  }
}
