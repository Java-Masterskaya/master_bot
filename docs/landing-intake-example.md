# Пример для владельцев лендинга: заявка → оценка → чат менеджеров

Пошаговый сценарий проверки основного потока: заявка с лендинга через intake API,
создание задания на ИИ-оценку и появление карточки/оценки в чате аккаунт-менеджеров.

Сценарий соответствует ТЗ: §9.2 «Intake API для лендинга», §8.5 «Сторона Java»,
§7 «Уведомления и outbox», §13 «Критерии приёмки» (блок «Лендинг»).

## Что понадобится

**Перед выполнением команд подготовьте окружение**

```bash
cp .env.example .env  # ⚠️ если файла .env ещё нет
```

**Заполните все значения переменных в .env-файле**

Для справки
- `INTAKE_TOKEN` — токен лендинга.
- `ADMIN_TOKEN` — токен администратора.
- Учётные данные для `psql` — из `.env`: `DB_USER` и `DB_PASSWORD`
  (в `DB_URL=jdbc:postgresql://localhost:5433/master-bot?currentSchema=db` имя БД — `master-bot`).
- Для появления оценки в чате: `EVALUATION_ENABLED=true` в `.env`, запущенный
    Python-оценщик (`evaluator` в compose) и доступный чат аккаунт-менеджеров.

**Затем загрузите переменные из `.env` и задайте `BASE_URL`**

```bash
set -a # Включить режим добавления переменных окружения
source .env # Выполнить файл `.env` в текущей оболочке, загрузив из него переменные
set +a # Отключить режим добавления переменных окружения

BASE_URL="http://localhost:8080" # этот или свой
```

**Запуск докера**
```bash
git submodule update --init --recursive
docker compose up --build -d # Сборка и запуск контейнеров
```

**Если будет нужен доступ к БД сервиса**

В `DB_URL` указан `currentSchema=db`, поэтому все таблицы
  лежат в схеме `db`. У `psql` по умолчанию `search_path = "$user", public`, и без
  явного указания схемы запросы вида `SELECT ... FROM evaluation_jobs` падают с
  `relation "evaluation_jobs" does not exist`.

  Подключение к контейнеру БД (сервис в `docker compose` называется **`db`**, не `postgres`):

  ```bash
  docker compose exec db psql -U "$DB_USER" -d master-bot
  ```

  Перед запросами обязательно выполните:

  ```sql
  SET search_path TO db;
  ```

  Либо указывайте схему явно в каждом запросе: `db.evaluation_jobs`, `db.applications` и т.д.
  В примерах ниже используется `SET search_path TO db;` — выполните его один раз в сессии
  `psql`, и дальнейшие запросы можно писать без префикса.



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

> `Idempotency-Key` должен быть новым для каждой новой заявки. Если запускаете
> сценарий повторно на том же стенде в пределах 7 дней (§9.2), используйте новый
> UUID: `IDEMPOTENCY_KEY=$(uuidgen)`.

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

Проверить, что дубля нет, можно и в БД:

```sql
SET search_path TO db;

SELECT id, number, status, source, created_at
FROM applications
WHERE id = '<applicationId>';
```

Должна быть ровно одна строка с этим `id`.

Если изменить тело при том же `Idempotency-Key` — ожидается **`422 Unprocessable Entity`**
(конфликт идемпотентности, §9.2).

Все 7 полей обязательны. Если поля нет или оно не проходит правила §6, ответ — **`422`**
с `fieldErrors`: имя поля и подсказка, что исправить.

## 3. Проверить карточку заявки

```bash
curl -i "$BASE_URL/api/v1/applications/$APPLICATION_ID" \
  -H "Authorization: Bearer $ADMIN_TOKEN"
```

Ожидаемый ответ: **`200 OK`**, JSON с брифом, источником, заявителем,
`raw_payload`, историей статусов и блоком `evaluation` (§9.1).
В блоке `evaluation` смотрите статус задания: `PENDING` → `COMPLETED` (или `FAILED`).
Если результата нет дольше `EVALUATION_TIMEOUT_MINUTES` (по умолчанию 60), сторож
переводит задание в `FAILED`, и оценку можно перезапустить (§8.2, `EV-04`).

## 4. Проверить чат аккаунт-менеджеров

Чат аккаунт-менеджеров задаётся переменными `MANAGERS_CHAT_CHANNEL` и
`MANAGERS_CHAT_ID` (§7). На тестовом стенде это Яндекс 360; если организация/токен/доступ
к чату отсутствуют, визуальная проверка невозможна — доставка проверяется по `outbox`
(см. ниже).

После шага 1 в чате должна появиться **карточка новой заявки**: номер, источник,
название, заказчик, заявитель, описание до 500 символов, ссылка на карточку.
После завершения оценки (`evaluation.status = COMPLETED`) — **сообщение с оценкой**:
рекомендация (`accept` / `reject` / `clarify` / `simplify` / `expertise`),
первые причины и число вопросов (§7, §8.5).

### Проверка через outbox (если чат недоступен)

```sql
SET search_path TO db;

SELECT id, event_type, channel, recipient, status, attempts, last_error, created_at
FROM outbox
WHERE event_type IN ('APPLICATION_CREATED', 'evaluation.requested', 'EVALUATION_COMPLETED')
ORDER BY created_at DESC
LIMIT 20;
```

Что ожидать:

- `APPLICATION_CREATED` — `channel` совпадает с `MANAGERS_CHAT_CHANNEL` (на тестовом
  стенде `yandex360`), `recipient = <MANAGERS_CHAT_ID>`, `status = 'SENT'` при доступном канале;
- при недоступном канале — `PENDING`/`FAILED` и `last_error` с причиной
  (например, «Message channel is unavailable», «Bot is not a member of the chat» — §5.3);
- событие с оценкой (`EVALUATION_COMPLETED` / `evaluation.requested` — в зависимости
  от реализации) появляется после `COMPLETED` и также имеет `channel`/`recipient`.

Если `channel` в outbox не совпадает с `MANAGERS_CHAT_CHANNEL` — проверьте, что
конфиг подхватился и адаптер включён (`channels.<name>.enabled=true`, §4.4;
для Яндекс 360 это `YANDEX360_ENABLED=true`).

### Проверка через БД (если недоступны и чат, и outbox-релей)

```sql
SET search_path TO db;

SELECT id, status, attempts, locked_at, locked_by, last_error, created_at, completed_at
FROM evaluation_jobs
WHERE application_id = '<applicationId>'
ORDER BY created_at DESC;
```

Статусы по CHECK `chk_evaluation_jobs_status`: `PENDING`, `RUNNING`, `RETRY`,
`COMPLETED`, `FAILED`. Активные — `PENDING`, `RUNNING`, `RETRY`.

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
его в БД вручную. После этого тот же `curl` вернёт `202`, а повторный — снова
`409` уже для нового задания.

### Ручное завершение активного задания (если оценщик недоступен)

```sql
SET search_path TO db;

UPDATE evaluation_jobs
SET status = 'COMPLETED',
    completed_at = now(),
    locked_at = NULL,
    locked_by = NULL
WHERE application_id = '<applicationId>'
  AND status IN ('PENDING', 'RUNNING', 'RETRY');
```

`locked_at`/`locked_by` обнуляются обязательно: иначе при переводе из `RUNNING`
сработает CHECK `chk_evaluation_jobs_lock_fields`. Статус `DONE` использовать
нельзя — его нет в CHECK; `DONE` — статус в NATS-сообщении результата
`eval.results.v1` (§8.3).

## 6. Проверка через SQL, если сторонние сервисы недоступны

Ниже — сводка запросов на случай, когда недоступен чат, оценщик, NATS или
outbox-релей. Все запросы — только чтение, кроме явно помеченного UPDATE.
Перед выполнением в сессии `psql` один раз выполните `SET search_path TO db;`.

**Заявка создана, источник LANDING, статус NEW:**

```sql
SET search_path TO db;

SELECT id, number, source, status, version, created_at
FROM applications
WHERE id = '<applicationId>';
```

**Идемпотентность intake (ключ сохранён, дубля нет):**

```sql
SET search_path TO db;

SELECT key, application_id, created_at
FROM intake_idempotency
WHERE key = '<idempotencyKey>';
```

**Задание оценки создано (в той же транзакции, что и заявка, §8.5):**

```sql
SET search_path TO db;

SELECT id, application_id, status, attempts, max_attempts, created_at, completed_at
FROM evaluation_jobs
WHERE application_id = '<applicationId>'
ORDER BY created_at DESC;
```

**Outbox: события созданы и отправлены (или ждут/упали):**

```sql
SET search_path TO db;

SELECT event_type, channel, recipient, status, attempts, last_error, created_at
FROM outbox
WHERE idempotency_key LIKE '%' || '<applicationId>' || '%'
   OR payload::text LIKE '%' || '<applicationId>' || '%'
ORDER BY created_at DESC;
```

**История статусов заявки (если проверяете переходы, §3):**

```sql
SET search_path TO db;

SELECT old_status, new_status, changed_by, reason, created_at
FROM application_status_history
WHERE application_id = '<applicationId>'
ORDER BY created_at;
```

**Проверка, что оценка не ушла в чат из-за недоступного канала:**

```sql
SET search_path TO db;

SELECT id, event_type, status, attempts, last_error
FROM outbox
WHERE status IN ('PENDING', 'FAILED')
ORDER BY created_at DESC
LIMIT 20;
```

Если здесь есть события по вашей заявке с `last_error`, это объясняет, почему
карточка/оценка не появились в чате: канал недоступен (§5.3, §5.2). После
восстановления канала outbox-релей доставит их: временные ошибки он повторяет 24 часа (§7).

## Чек-лист «Готово»

- [ ] `POST /api/v1/intake/applications` → `201 {id, number}`, заявка `NEW` `LANDING`.
- [ ] Повтор с тем же `Idempotency-Key` и телом → `200` с тем же `id`, без дубля.
- [ ] Тот же ключ с другим телом → `422`.
- [ ] `GET /api/v1/applications/{id}` → `200`, есть блок `evaluation`.
- [ ] `evaluation_jobs` содержит задание для заявки (`PENDING`/`RUNNING`/`COMPLETED`/`FAILED`).
- [ ] В чате аккаунт-менеджеров появилась карточка заявки — или, если чат недоступен,
  в `outbox` есть `APPLICATION_CREATED` с ожидаемым `channel`/`recipient` и `status`
  (`SENT`/`PENDING`/`FAILED` + `last_error`).
- [ ] После завершения оценки в чате появилось сообщение с рекомендацией — или в `outbox`
  есть событие с оценкой; при недоступном канале — `PENDING`/`FAILED` с `last_error`.
- [ ] `POST .../evaluations` сразу после intake → `409`; после завершения
  активного задания → `202`, затем снова `409`.

## См. также

- Postman-коллекция `postman/master_bot_postman_collection.json` — тот же сценарий
  в виде готовых запросов и тестов (разделы 0. Intake и 2. Evaluation).
- ТЗ: §8.2 «Транспорт: очередь NATS JetStream», §8.5 «Сторона Java»,
  §9.1 «Admin API», §9.2 «Intake API для лендинга», §7 «Уведомления и outbox»,
  §5.2 «Telegram», §5.3 «Яндекс 360 (Телемост)».