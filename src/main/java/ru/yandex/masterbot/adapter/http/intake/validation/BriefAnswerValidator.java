package ru.yandex.masterbot.adapter.http.intake.validation;

import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import ru.yandex.masterbot.domain.brief.BriefField;

/** Проверяет ответ правилами {@link BriefField}. */
public class BriefAnswerValidator implements ConstraintValidator<BriefAnswer, String> {

  private BriefField field;

  @Override
  public void initialize(BriefAnswer annotation) {
    field = annotation.value();
  }

  @Override
  public boolean isValid(String value, ConstraintValidatorContext context) {
    if (value != null && field.isValid(value.trim())) {
      return true;
    }
    context.disableDefaultConstraintViolation();
    context.buildConstraintViolationWithTemplate(field.errorHint()).addConstraintViolation();
    return false;
  }
}
