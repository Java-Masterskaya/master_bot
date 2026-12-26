package ru.yandex.masterbot.adapter.http.intake.validation;

import jakarta.validation.Constraint;
import jakarta.validation.Payload;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import ru.yandex.masterbot.domain.brief.BriefField;

/** Обязательный ответ брифа: правила и подсказка берутся из {@link BriefField}, как у бота. */
@Target(ElementType.FIELD)
@Retention(RetentionPolicy.RUNTIME)
@Constraint(validatedBy = BriefAnswerValidator.class)
public @interface BriefAnswer {

  BriefField value();

  String message() default "Некорректное значение";

  Class<?>[] groups() default {};

  Class<? extends Payload>[] payload() default {};
}
