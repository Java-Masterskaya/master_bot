package ru.yandex.masterbot.application.evaluation.model;

import java.util.UUID;

/**
 * Данные заявки, необходимые для формирования запроса на оценку.
 *
 * @param id идентификатор заявки
 * @param projectName название проекта
 * @param customerOrganization организация-заказчик
 * @param productDescription описание продукта
 * @param expectedResultMvp ожидаемый результат MVP
 * @param techStackRequirements технологический стек и ограничения
 * @param deadlineText сроки и дедлайны
 * @param customerContact контакт заказчика
 */
public record ApplicationEvaluationData(
    UUID id,
    String projectName,
    String customerOrganization,
    String productDescription,
    String expectedResultMvp,
    String techStackRequirements,
    String deadlineText,
    String customerContact) {}
