package ru.yandex.masterbot.application.notification;

import java.util.EnumMap;
import java.util.Map;
import ru.yandex.masterbot.domain.brief.Brief;
import ru.yandex.masterbot.domain.brief.BriefField;

final class NotificationTestData {
  private NotificationTestData() {}

  static Brief brief(String description) {
    Map<BriefField, String> fields = new EnumMap<>(BriefField.class);
    fields.put(BriefField.PROJECT_NAME, "CRM <project>");
    fields.put(BriefField.CUSTOMER_ORGANIZATION, "Customer & Co");
    fields.put(BriefField.PRODUCT_DESCRIPTION, description);
    fields.put(BriefField.EXPECTED_RESULT_MVP, "A working CRM application");
    fields.put(BriefField.TECH_STACK_REQUIREMENTS, "Java");
    fields.put(BriefField.DEADLINE_TEXT, "Three months");
    fields.put(BriefField.CUSTOMER_CONTACT, "customer@example.org");
    return new Brief(fields);
  }

  static Brief brief() {
    return brief("A CRM application for tracking incoming customer requests.");
  }
}
