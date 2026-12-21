package ru.yandex.masterbot.application.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import ru.yandex.masterbot.application.application.ApplicationCreated;
import ru.yandex.masterbot.application.application.StatusChanged;
import ru.yandex.masterbot.domain.ApplicationStatus;
import ru.yandex.masterbot.domain.requester.Requester;
import ru.yandex.masterbot.port.MessengerCapabilities;
import ru.yandex.masterbot.test.TestMessengerCapabilities;

class NotificationTemplatesTest {
  private final NotificationTemplates templates = new NotificationTemplates();
  private final TestMessengerCapabilities plain = new TestMessengerCapabilities(6000, true, true);

  @Test
  void rendersFourTemplatesAndCommentOnlyForRequester() {
    ApplicationCreated created =
        new ApplicationCreated(
            UUID.randomUUID(),
            42,
            "DIALOG",
            NotificationTestData.brief(),
            new Requester("telegram", "user", "chat", "Ivan"));
    StatusChanged changed =
        new StatusChanged(
            created.id(),
            42,
            ApplicationStatus.IN_REVIEW,
            "Please clarify <details>",
            1,
            created.requester());
    assertThat(templates.formatRequesterConfirmation(created)).isEqualTo("Заявка принята, №42.");
    assertThat(templates.formatManagersCard(created, plain))
        .isEqualTo(
            "Новая заявка №42\n"
                + "Источник: DIALOG\n"
                + "Название: CRM <project>\n"
                + "Заказчик: Customer & Co\n"
                + "Заявитель: Ivan\n"
                + "Описание: A CRM application for tracking incoming customer requests.");
    assertThat(templates.formatRequesterStatus(changed, plain))
        .isEqualTo(
            "Статус заявки №42 изменён на IN_REVIEW.\n"
                + "Комментарий менеджера: Please clarify <details>");
    assertThat(templates.formatManagersStatus(changed))
        .isEqualTo("Статус заявки №42 изменён на IN_REVIEW.");
  }

  @Test
  void omitsBlankCommentAndUsesFallbackName() {
    for (String comment : new String[] {null, "", "  "}) {
      StatusChanged event =
          new StatusChanged(UUID.randomUUID(), 1, ApplicationStatus.ACCEPTED, comment, 2, null);
      assertThat(templates.formatRequesterStatus(event, plain))
          .isEqualTo(templates.formatManagersStatus(event));
    }
    for (Requester requester : new Requester[] {null, new Requester("LANDING", null, null, " ")}) {
      ApplicationCreated event =
          new ApplicationCreated(
              UUID.randomUUID(), 1, "LANDING", NotificationTestData.brief(), requester);
      assertThat(templates.formatManagersCard(event, plain)).contains("Заявитель: не указан");
    }
  }

  @Test
  void truncatesDescriptionByUnicodeCodePoints() {
    ApplicationCreated event =
        new ApplicationCreated(
            UUID.randomUUID(), 1, "DIALOG", NotificationTestData.brief("😀".repeat(501)), null);
    String card = templates.formatManagersCard(event, plain);
    assertThat(card.substring(card.indexOf("Описание: ") + "Описание: ".length()))
        .isEqualTo("😀".repeat(500));
  }

  @Test
  void limitsEscapedLongCommentWithoutSplittingUnicodeOrEscapeSequences() {
    String original = "😀&".repeat(1000);
    StatusChanged event =
        new StatusChanged(UUID.randomUUID(), 1, ApplicationStatus.IN_REVIEW, original, 1, null);
    String prefix = "Статус заявки №1 изменён на IN_REVIEW.\nКомментарий менеджера: ";
    int limit = prefix.codePointCount(0, prefix.length()) + 13;
    MessengerCapabilities expanding = mock(MessengerCapabilities.class);
    when(expanding.maxTextLength()).thenReturn(limit);
    when(expanding.escapeUserText(anyString()))
        .thenAnswer(invocation -> ((String) invocation.getArgument(0)).replace("&", "&amp;"));

    String text = templates.formatRequesterStatus(event, expanding);

    assertThat(text).isEqualTo(prefix + "😀&amp;😀&amp;😀");
    assertThat(text.codePointCount(0, text.length())).isEqualTo(limit);
    assertThat(event.comment()).isEqualTo(original);
  }

  @Test
  void omitsCommentWhenNoWholeEscapedCharacterFits() {
    StatusChanged event =
        new StatusChanged(UUID.randomUUID(), 1, ApplicationStatus.IN_REVIEW, "&", 1, null);
    String prefix = templates.formatManagersStatus(event) + "\nКомментарий менеджера: ";
    MessengerCapabilities expanding = mock(MessengerCapabilities.class);
    when(expanding.maxTextLength()).thenReturn(prefix.codePointCount(0, prefix.length()) + 4);
    when(expanding.escapeUserText("&")).thenReturn("&amp;");
    assertThat(templates.formatRequesterStatus(event, expanding))
        .isEqualTo(templates.formatManagersStatus(event));
  }
}
