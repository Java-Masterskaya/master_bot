# Конфигурация сборка и запуск

**Содержание:**

- [Конфигурация](#Конфигурация)
- [Сборка](#Сборка)
- [Запуск]()
    - [Запуск всего окружения в Docker](#запуск-всего-окружения-в-docker)
    - [Локальный запуск: NATS в Docker + приложение на хосте](#локальный-запуск-nats-в-docker--приложение-на-хосте)
        - [Вариант A. PostgreSQL установлен локально](#вариант-a-postgresql-установлен-локально)
        - [Вариант B. PostgreSQL в Docker](#вариант-b-postgresql-в-docker)
    - [Управление Docker](#управление-docker)
- [Проверка после запуска](#проверка-после-запуска)

---

## Конфигурация

Настройки `app` задаются переменными окружения; секреты не хранятся в файле
конфигурации. Для локального запуска скопируйте `.env.example` в `.env`,
укажите в `.env` секреты (пароль базы и необходимые токены) и другие нужные
значения, затем загрузите их в окружение shell:

```bash
cp .env.example .env # ⚠️ Если файла еще нет - скопировать файл-шаблон `.env.example` в рабочий файл `.env`
```

```bash
set -a # Включить режим добавления переменных окружения
source .env # Выполнить файл `.env` в текущей оболочке, загрузив из него переменные
set +a # Отключить режим добавления переменных окружения
```

Файл `.env` исключён из Git. Значение `DB_PASSWORD` в примере предназначено
только для локальной базы из `docker-compose.yaml`. Пустые токены допустимы,
пока соответствующий канал выключен. Для включённого канала токен обязателен.

| Ключ                             | Переменная окружения    | Значение по умолчанию                                          |
|----------------------------------|-------------------------|----------------------------------------------------------------|
| `app.db.url`                     | `DB_URL`                | `jdbc:postgresql://localhost:5433/master-bot?currentSchema=db` |
| `app.db.username`                | `DB_USER`               | `dbuser`                                                       |
| `app.db.password`                | `DB_PASSWORD`           | пусто                                                          |
| `app.admin.token`                | `ADMIN_TOKEN`           | пусто                                                          |
| `app.intake.token`               | `INTAKE_TOKEN`          | пусто                                                          |
| `app.nats.url`                   | `NATS_URL`              | `nats://localhost:4222`                                        |
| `app.channels.telegram.enabled`  | `TELEGRAM_ENABLED`      | `false`                                                        |
| `app.channels.telegram.token`    | `TELEGRAM_TOKEN`        | пусто                                                          |
| `app.channels.telegram.mode`     | `TELEGRAM_MODE`         | `polling`                                                      |
| `app.channels.yandex360.enabled` | `YANDEX360_ENABLED`     | `false`                                                        |
| `app.channels.yandex360.token`   | `YANDEX360_TOKEN`       | пусто                                                          |
| `app.channels.yandex360.mode`    | `YANDEX360_MODE`        | `polling`                                                      |
| `app.managers-chat.channel`      | `MANAGERS_CHAT_CHANNEL` | `yandex360`                                                    |
| `app.managers-chat.chat-id`      | `MANAGERS_CHAT_ID`      | пусто                                                          |
| `app.evaluation.enabled`         | `EVALUATION_ENABLED`    | `false`                                                        |
| `app.evaluation.timeout-minutes` | `EVALUATION_TIMEOUT_MINUTES` | `60`                                                      |

При `EVALUATION_ENABLED=false` NATS не нужен. При `true` сервис стартует и принимает
заявки и без NATS: запросы на оценку ждут в outbox, а health показывает `DOWN`.

Режим канала: `polling` или `webhook`; реализация каналов появится в отдельных
задачах. Логи выводятся в JSON; HTTP-ответ содержит сгенерированный
`X-Correlation-ID`, а логи операции — поле `correlationId`. Фоновые задачи
стандартных исполнителя и планировщика Spring получают собственный ID при
каждом запуске. Для самостоятельно созданных потоков используйте
`CorrelationId.decorate`. Сервер завершает работу в режиме `graceful shutdown`.

---

## Сборка

```bash
# Сборка jar + все проверки
./gradlew build
```

```bash
# сборка без тестов (если нужно быстро)
./gradlew build -x test
```

Готовый артефакт: `build/libs/master-bot-<version>.jar`.

---

## Запуск проекта

---

### Запуск всего окружения в Docker

Compose запускает **PostgreSQL + NATS (JetStream) + приложение + оценщик**. Для контейнера
приложения адреса базы и NATS задаются внутри сети Compose автоматически.
Здесь используется только `.env`, профиль `local` не нужен.

```bash
cp .env.example .env  # ⚠️ если файла .env ещё нет
```

```bash
git submodule update --init --recursive
docker compose up --build -d # Сборка и запуск контейнеров
```

```bash
docker compose ps # Все четыре сервиса должны стать 'healthy'
```

> ⚠️ При изменении `DB_USER` или `DB_PASSWORD` существующий том PostgreSQL не
> переинициализируется: измените учётные данные в базе или сбросьте тома.
> См. [Управление Docker](#управление-docker)

Для сброса данных при новом запуске удобно использовать следующую команду:

```bash
docker compose up --remove-orphans   # перезапуск со сбросом старых данных (например после изменений в docker-compose.yaml)
```

---

### Стенд без внешних ключей

Telegram, Яндекс 360 и LLM заменяет один мок-сервис `mocks`. Он запускается только
с профилем `mock`, все настройки лежат в `.env.mock`.

```bash
docker compose --env-file .env.mock --profile mock up --build --wait
```

Написать боту и посмотреть, что он ответил:

```bash
curl localhost:8090/ctl -d '{"channel": "telegram", "user": "777", "text": "/start"}'
curl localhost:8090/ctl
```

Ответы мока LLM начинаются с `[MOCK]`: о качестве настоящих оценок они ничего не говорят.

---

### Локальный запуск: NATS в Docker + приложение на хосте

Приложение запускается на хосте с профилем `local` и использует
`application-local.yaml` — все адреса и учётные данные берутся из этого файла, **переменные окружения и `.env`
не нужны**. NATS поднимается в Docker;
PostgreSQL — либо локально установленный, либо в Docker (см. варианты ниже).

Запустите NATS (JetStream) в Docker:

```bash
docker compose up -d nats
```

#### Вариант A. PostgreSQL установлен локально

Убедитесь, что параметры подключения в `application-local.yaml` (`DB_URL`,
`DB_USER`, `DB_PASSWORD`) соответствуют вашей локальной базе.

#### Вариант B. PostgreSQL в Docker

```bash
docker compose up -d postgres
```

#### Запуск приложения с профилем

Через Gradle:

Профиль `local`
```bash
./gradlew bootRun --args='--spring.profiles.active=local' --stacktrace
```

Второй инстанс (если нужно несколько) `local` - в новом терминале
```bash
./gradlew bootRun --args='--spring.profiles.active=local --server.port=8081' --stacktrace
```

Для прода профиль `prod` (для `prod` необходимо заполнить в [application-prod.yml](../src/main/resources/application-prod.yml) недостающие значения токенов)
```bash
./gradlew bootRun --args='--spring.profiles.active=prod' --stacktrace
```

Или напрямую из IntelliJ IDEA (без Gradle):

1. **Run → Edit Configurations… → + → Spring Boot** (или **Application**).
2. Укажите главный класс приложения (например `MasterBotApplication`).
3. В поле **Program arguments** добавьте:

   ```
   --spring.profiles.active=local
   ```

Или через собранный jar:

```bash
java -jar build/libs/master_bot-0.0.1-SNAPSHOT.jar --spring.profiles.active=local
```

---

### Управление Docker

**Управление мышкой:**

Управлять докером можно из Intellij Idea -> кнопка-Servises -> Docker.  
Для подключения [docker-compose.yaml](../docker-compose.yaml) к Intellij Idea, откройте его и нажмите
кнопку Synchronyze в правом верхнем углу.

**Управление командами:**

```bash
docker compose logs -f          # логи всех сервисов
```

```bash
docker compose logs -f app      # только приложение
```

```bash
docker compose down             # остановить, сохранив данные
```

```bash
docker compose down -v          # удалить также данные PostgreSQL и JetStream
```

```bash
docker compose up --remove-orphans   # перезапуск со сбросом старых данных (например после изменений в docker-compose.yaml)
```

---

## Проверка после запуска

**1. Проверка в логах**

`Tomcat started on port 8080` в JSON-логах означает, что веб-сервер запущен.
Gradle может продолжать показывать `80% EXECUTING` и `:bootRun` — это нормально,
пока приложение работает. Для остановки нажмите `Ctrl+C` в терминале, где
запущен `bootRun`.

**2. Проверка актуатора**

```bash
curl http://localhost:8080/actuator/health
# {"status":"UP"}
```

**3. Проверка сваггера**

Swagger UI доступен по адресу http://localhost:8080/swagger-ui.html.


## Webhook Telegram (TG-04)

Для публичного приёма обновлений задайте `TELEGRAM_ENABLED=true`,
`TELEGRAM_MODE=webhook`, `TELEGRAM_WEBHOOK_URL` (полный внешний HTTPS URL,
обычно `https://<host>/api/v1/telegram/webhook`) и `TELEGRAM_WEBHOOK_SECRET`.
Секрет — 1–256 символов `A-Z`, `a-z`, `0-9`, `_`, `-`; это отдельное значение,
не токен бота. Сертификат должен быть доверенным Telegram; внешний порт —
443, 80, 88 или 8443. При reverse proxy внешний путь может отличаться от внутреннего.

При старте в отдельном виртуальном потоке выполняется `setWebhook` с `max_connections=1`,
`allowed_updates=[message, callback_query]` и сохранением накопленных updates.
Ошибка настройки webhook оставляет только Telegram неготовым: webhook отвечает 503,
остальные каналы продолжают работать. При временных ошибках (сеть, некорректный ответ,
429 и 5xx) выполняются повторы с экспоненциальным backoff: базовая пауза от 1 до 30 секунд
и jitter ±20%. Положительный `retry_after` задаёт минимальное
ожидание с дополнительным неотрицательным jitter. После успеха, постоянной ошибки (4xx, кроме 429) или
остановки приложения повторы прекращаются. При постоянной ошибке нужно
устранить ее причину и перезапустить экземпляр. Polling health для webhook остаётся `UNKNOWN`;
ошибка настройки видна в журнале без секретов. При остановке webhook не удаляется.

Запросы аутентифицируются заголовком `X-Telegram-Bot-Api-Secret-Token`;
без него или с неверным секретом возвращается 401. Ответ 200 выдаётся после
фиксации inbox, состояния диалога и outbox, либо при штатном игнорировании
update/терминальном статусе inbox. Техническая ошибка возвращает 503;
повторную доставку выполняет Telegram. Записи outbox не означают немедленную
отправку ответа: доставку выполняет отдельный релей.

Несколько экземпляров должны использовать одну PostgreSQL и одинаковую
конфигурацию Telegram. Локальная блокировка и существующий advisory lock
сериализуют обработку; занятость возвращает 503. Advisory lock удерживает
отдельное соединение БД до завершения бизнес-транзакции. Потеря этого соединения
не откатывает бизнес-транзакцию автоматически; строгий порядок updates также
не гарантируется. Telegram ограничивает срок хранения и повторные попытки:
неограниченная недоступность сервиса может привести к потере событий.

Для возврата к polling остановите прежних получателей, задайте
`TELEGRAM_MODE=polling` и перезапустите приложение. Существующий polling lifecycle
запускается асинхронно. В начале первого `fetch` источник выполняет `deleteWebhook`;
до успешного удаления `getUpdates` не вызывается. При ошибке CH-02 фиксирует её
в polling health и повторяет попытку с существующим backoff без перезапуска
приложения. После успешного удаления следующие `fetch` больше не вызывают
`deleteWebhook`, в том числе после ошибки `getUpdates`. URL и секрет webhook
в polling-режиме не обязательны. Одновременная работа экземпляров с разными
режимами не поддерживается.

Практическое измерение задержки для текста и callback выполняется в
`TelegramWebhookIntegrationTest`; тест явно использует mock Bot API и настоящую
PostgreSQL. Для эксплуатационной задержки дополнительно измерьте запросы с
тестовым ботом и публичным HTTPS: callback включает сетевой `answerCallbackQuery`.
