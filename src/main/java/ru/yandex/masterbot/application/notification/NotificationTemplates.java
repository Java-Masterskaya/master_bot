package ru.yandex.masterbot.application.notification;

import org.springframework.stereotype.Component;
import ru.yandex.masterbot.application.application.ApplicationCreated;
import ru.yandex.masterbot.application.application.StatusChanged;
import ru.yandex.masterbot.domain.brief.BriefField;
import ru.yandex.masterbot.port.MessengerCapabilities;

/** Четыре текста уведомлений; пользовательские поля экранируются для получателя. */
@Component
public class NotificationTemplates {
  public String formatRequesterConfirmation(ApplicationCreated event) {
    return "Заявка принята, №" + event.number() + ".";
  }

  public String formatRequesterStatus(StatusChanged event, MessengerCapabilities capabilities) {
    String header = formatManagersStatus(event);
    int limit = capabilities.maxTextLength();
    if (header.codePointCount(0, header.length()) > limit) {
      throw new IllegalArgumentException("Status notification header exceeds channel limit");
    }
    if (event.comment() == null || event.comment().isBlank()) {
      return header;
    }
    String prefix = header + "\nКомментарий менеджера: ";
    int budget = limit - prefix.codePointCount(0, prefix.length());
    if (budget <= 0) {
      return header;
    }
    // Экранируем целый Unicode-префикс исходного комментария; готовые escape-последовательности не
    // режем.
    String comment = event.comment();
    int low = 1;
    int high = comment.codePointCount(0, comment.length());
    String fitted = null;
    while (low <= high) {
      int count = low + (high - low) / 2;
      String escaped =
          capabilities.escapeUserText(comment.substring(0, comment.offsetByCodePoints(0, count)));
      if (escaped.codePointCount(0, escaped.length()) <= budget) {
        fitted = escaped;
        low = count + 1;
      } else {
        high = count - 1;
      }
    }
    return fitted == null ? header : prefix + fitted;
  }

  public String formatManagersCard(ApplicationCreated event, MessengerCapabilities capabilities) {
    String name = event.requester() == null ? null : event.requester().name();
    String description = event.brief().answers().get(BriefField.PRODUCT_DESCRIPTION);
    int length = description.codePointCount(0, description.length());
    description =
        description.substring(0, description.offsetByCodePoints(0, Math.min(500, length)));
    return "Новая заявка №"
        + event.number()
        + "\nИсточник: "
        + capabilities.escapeUserText(event.source())
        + "\nНазвание: "
        + capabilities.escapeUserText(event.brief().answers().get(BriefField.PROJECT_NAME))
        + "\nЗаказчик: "
        + capabilities.escapeUserText(event.brief().answers().get(BriefField.CUSTOMER_ORGANIZATION))
        + "\nЗаявитель: "
        + (name == null || name.isBlank() ? "не указан" : capabilities.escapeUserText(name))
        + "\nОписание: "
        + capabilities.escapeUserText(description);
  }

  public String formatManagersStatus(StatusChanged event) {
    return "Статус заявки №%d изменён на %s.".formatted(event.number(), event.status());
  }
}
