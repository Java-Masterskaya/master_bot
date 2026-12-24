# Пример для владельцев лендинга: заявка → оценка → чат менеджеров

Пошаговый сценарий проверки основного потока: заявка с лендинга через intake API,
создание задания на ИИ-оценку и появление карточки/оценки в чате аккаунт-менеджеров.

Сценарий соответствует ТЗ: §9.2 «Intake API для лендинга», §8.5 «Сторона Java»,
§7 «Уведомления и outbox», §13 «Критерии приёмки» (блок «Лендинг»).

## Что понадобится

- Запущенный сервис (`docker compose up`) и доступный `BASE_URL` (по умолчанию `http://localhost:8080`).
- `INTAKE_TOKEN` — токен лендинга (из `.env`, переменная `INTAKE_TOKEN`).
- `ADMIN_TOKEN` — токен администратора (из `.env`, переменная `ADMIN_TOKEN`).
- Для появления оценки: `EVALUATION_ENABLED=true` в `.env` и запущенный Python-оценщик
  (сервис `evaluator` в compose). Без оценщика задание остаётся `PENDING`,
  а перезапуск оценки возвращает `409` — это штатно (§8.2, §9.1).

## 1. Отправить заявку «как от лендинга»

```bash
curl -i -X POST "$BASE_URL/api/v1/intake/applications" \
  -H "Authorization: Bearer $INTAKE_TOKEN" \
  -H "Content-Type: application/json" \
  -H "Idempotency-Key: 550e8400-e29b-41d4-a716-446655440000" \
  -d '{
    "projectName": "CRM для отдела продаж",
    "customerOrganization": "ООО Ромашка",
    "productDescription": "Необходимо разработать CRM-систему для автоматизации работы отдела продаж и учёта взаимодействий с клиентами.",
    "expectedResultMvp": "Автоматизация обработки заявок и ведения клиентской базы.",
    "techStackRequirements": "Java, Spring Boot, PostgreSQL",
    "deadlineText": "3 месяца",
    "customerContact": "manager@example.com"
  }'
```

Ожидаемый ответ: **`201 Created`**, тело `{"id": "<uuid>", "number": <n>}`.
Заявка создаётся со статусом `NEW`, источник `LANDING`; в той же транзакции
создаётся задание оценки `PENDING` и outbox-события (§8.5, §7).

Сохраните `id` из ответа — он понадобится дальше:

```bash
APPLICATION_ID="<id из ответа>"
```

## 2. Повторить тот же запрос с тем же ключом

```bash
curl -i -X POST "$BASE_URL/api/v1/intake/applications" \
  -H "Authorization: Bearer $INTAKE_TOKEN" \
  -H "Content-Type: application/json" \
  -H "Idempotency-Key: 550e8400-e29b-41d4-a716-446655440000" \
  -d '{
    "projectName": "CRM для отдела продаж",
    "customerOrganization": "ООО Ромашка",
    "productDescription": "Необходимо разработать CRM-систему для автоматизации работы отдела продаж и учёта взаимодействий с клиентами.",
    "expectedResultMvp": "Автоматизация обработки заявок и ведения клиентской базы.",
    "techStackRequirements": "Java, Spring Boot, PostgreSQL",
    "deadlineText": "3 месяца",
    "customerContact": "manager@example.com"
  }'
```

Ожидаемый ответ: **`200 OK`**, тот же `id` и `number`. Дубль не создаётся (§9.2).

Если изменить тело при том же `Idempotency-Key` — ожидается **`422 Unprocessable Entity`**
(конфликт идемпотентности, §9.2).

## 3. Проверить карточку заявки

```bash
curl -i "$BASE_URL/api/v1/applications/$APPLICATION_ID" \
  -H "Authorization: Bearer $ADMIN_TOKEN"
```

Ожидаемый ответ: **`200 OK`**, JSON с брифом, источником, заявителем,
`raw_payload`, историей статусов и блоком `evaluation` (§9.1).
В блоке `evaluation` смотрите статус задания: `PENDING` → `RUNNING` → `COMPLETED`
(или `FAILED`). Пока задание `PENDING`, сторож его не трогает; в `FAILED`
оно уходит только из `RUNNING` по истечении `timeout-minutes` (§8.2, `EV-04`).

## 4. Проверить чат аккаунт-менеджеров

Это ручной шаг: admin API не отдаёт outbox, поэтому чат проверяется глазами.

После шага 1 в чате аккаунт-менеджеров (чат задаётся конфигом
`managers-chat.{channel, chatId}`, §7) должна появиться **карточка новой заявки**:
номер, источник, название, заказчик, заявитель, описание до 500 символов,
ссылка на карточку.

После завершения оценки (шаг 3, `evaluation.status = COMPLETED`) в тот же чат
должно прийти **сообщение с оценкой**: рекомендация (`accept` / `reject` /
`clarify` / `simplify` / `expertise`), первые причины и число вопросов
(§7, §8.5). Если канал умеет треды — ответом в тред карточки.

Если оценщик не запущен, сообщение с оценкой не появится: задание останется
`PENDING`, а перезапуск оценки вернёт `409` — это штатно (§8.2, §9.1).

## 5. Перезапуск оценки (опционально)

Сразу после intake активное задание уже есть (`PENDING`), поэтому:

```bash
curl -i -X POST "$BASE_URL/api/v1/applications/$APPLICATION_ID/evaluations" \
  -H "Authorization: Bearer $ADMIN_TOKEN"
```

Ожидаемый ответ: **`409 Conflict`** с `ProblemDetail`
(`title: "Evaluation already running"`, §9.1, §13).

Чтобы получить **`202 Accepted`** (создано новое задание), активное задание
должно быть завершено: дождитесь оценщика (`COMPLETED`/`FAILED`) либо завершите
его в БД вручную (см. комментарий в Postman-коллекции, шаг «Подготовка:
завершить активное задание»). После этого тот же `curl` вернёт `202`,
а повторный — снова `409` уже для нового задания.

## Чек-лист «Готово»

- [ ] `POST /api/v1/intake/applications` → `201 {id, number}`, заявка `NEW` `LANDING`.
- [ ] Повтор с тем же `Idempotency-Key` и телом → `200` с тем же `id`, без дубля.
- [ ] Тот же ключ с другим телом → `422`.
- [ ] `GET /api/v1/applications/{id}` → `200`, есть блок `evaluation`.
- [ ] В чате аккаунт-менеджеров появилась карточка заявки.
- [ ] После завершения оценки в чате появилось сообщение с рекомендацией
  (при `EVALUATION_ENABLED=true` и запущенном оценщике).
- [ ] `POST .../evaluations` сразу после intake → `409`; после завершения
  активного задания → `202`, затем снова `409`.

## См. также

- Postman-коллекция `postman/master_bot_postman_collection.json` — тот же сценарий
  в виде готовых запросов и тестов (разделы 0. Intake и 2. Evaluation).
- ТЗ: §8.2 «Транспорт: очередь NATS JetStream», §8.5 «Сторона Java»,
  §9.1 «Admin API», §9.2 «Intake API для лендинга», §7 «Уведомления и outbox».
