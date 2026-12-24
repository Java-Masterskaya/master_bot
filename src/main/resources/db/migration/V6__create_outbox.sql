-- =============================================================================
-- V6__create_outbox.sql
--
-- Очередь исходящих сообщений и событий (Transactional Outbox Pattern).
--
-- Проблема:
--   1. Приложение сохраняет заявку в БД.
--   2. Приложение должно отправить сообщение пользователю.
--   3. Внешний API может быть временно недоступен.
--
-- Решение:
--   1. В одной транзакции сохранить заявку и запись в outbox.
--   2. Отдельный worker выбирает ожидающие записи.
--   3. Отправляет сообщение во внешний канал.
--   4. Обновляет статус записи.
--
-- Outbox обеспечивает надёжное хранение и повторные попытки отправки,
-- но не гарантирует exactly-once доставку. Для защиты от дубликатов
-- нужен idempotency_key на стороне получателя.
--
-- Поддерживаются два вида записей:
--   1. Сообщение мессенджера: channel + recipient + text (payload IS NULL).
--   2. Generic payload-событие во внешнюю систему, например NATS JetStream:
--      payload (channel, recipient, text IS NULL).
-- =============================================================================

CREATE TABLE outbox (

    -- Уникальный идентификатор исходящего события.
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    -- Тип события.
    -- Например: APPLICATION_CREATED, APPLICATION_STATUS_CHANGED,
    -- EVALUATION_COMPLETED.
    event_type VARCHAR(100) NOT NULL,

    -- Канал доставки (TELEMOST, LANDING).
    -- Для generic payload-событий может быть NULL.
    channel VARCHAR(50),

    -- Адресат сообщения во внешней системе.
    -- Для generic payload-событий может быть NULL.
    recipient VARCHAR(255),

    -- Текст отправляемого сообщения.
    -- Для generic payload-событий может быть NULL.
    text TEXT,

    -- Generic payload для событий, доставляемых не в мессенджеры,
    -- а во внешние системы (например, NATS JetStream).
    -- Для обычных сообщений мессенджера остаётся NULL.
    payload JSONB,

    -- Кнопки или дополнительные элементы интерфейса.
    -- По умолчанию кнопок нет.
    buttons JSONB NOT NULL DEFAULT '[]'::jsonb,

    -- Ключ идемпотентности исходящего события.
    -- UNIQUE предотвращает повторное создание одного и того же события.
    -- Например: application:550e8400:created:telemost
    idempotency_key VARCHAR(255) NOT NULL UNIQUE,

    -- Состояние отправки:
    --   PENDING    — ожидает отправки;
    --   PROCESSING — отправляется;
    --   SENT       — успешно отправлено;
    --   FAILED     — окончательная ошибка отправки.
    status VARCHAR(50) NOT NULL DEFAULT 'PENDING',

    -- Количество выполненных попыток отправки.
    attempts INTEGER NOT NULL DEFAULT 0,

    -- Время, раньше которого повторная отправка не должна выполняться.
    -- Используется для retry/backoff.
    next_attempt_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    -- Текст последней ошибки отправки.
    last_error TEXT,

    -- Время создания записи.
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    -- Время последнего изменения записи.
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    -- Количество попыток не может быть отрицательным.
    CONSTRAINT outbox_attempts_non_negative
        CHECK (attempts >= 0),

    -- У каждой записи должен быть либо payload, либо набор полей сообщения.
    CONSTRAINT outbox_delivery_data_check
        CHECK (
            (
                payload IS NOT NULL
                AND channel IS NULL
                AND recipient IS NULL
                AND text IS NULL
            )
            OR
            (
                payload IS NULL
                AND channel IS NOT NULL
                AND recipient IS NOT NULL
                AND text IS NOT NULL
            )
        )
);

-- -------------------------------------------------------------------------
-- Частичный индекс ожидающих отправки сообщений
-- -------------------------------------------------------------------------

-- Индексируются только записи со статусом PENDING.
--
-- Типичный запрос worker:
--
-- SELECT *
-- FROM outbox
-- WHERE status = 'PENDING'
--   AND next_attempt_at <= NOW()
-- ORDER BY next_attempt_at
-- LIMIT 100;
--
-- WHERE status = 'PENDING' уменьшает размер индекса и ускоряет работу worker.
-- Для конкурентной обработки несколькими worker рекомендуется использовать
-- SELECT ... FOR UPDATE SKIP LOCKED.

CREATE INDEX idx_outbox_pending_next_attempt
    ON outbox (next_attempt_at)
    WHERE status = 'PENDING';