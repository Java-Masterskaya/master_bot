-- =============================================================================
-- V2__create_application_status_history.sql
--
-- История переходов заявки между статусами.
--
-- Позволяет:
--   1. Восстанавливать историю обработки заявки.
--   2. Анализировать время нахождения в каждом статусе.
--   3. Отслеживать, кто и по какой причине изменил статус.
--   4. Разбирать ошибки бизнес-процессов.
-- =============================================================================

CREATE TABLE application_status_history (

    -- Уникальный идентификатор события истории.
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    -- Ссылка на заявку.
    -- ON DELETE CASCADE: при удалении заявки история удаляется.
    application_id UUID NOT NULL
        REFERENCES applications(id)
        ON DELETE CASCADE,

    -- Статус до изменения.
    -- NULL допускается для первого события (предыдущего статуса не было).
    old_status VARCHAR(50),

    -- Статус после изменения.
    new_status VARCHAR(50) NOT NULL,

    -- Кто инициировал изменение: SYSTEM, ADMIN, USER и т.п.
    changed_by VARCHAR(255),

    -- Причина изменения статуса.
    reason TEXT,

    -- Время изменения статуса.
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

-- Индекс для получения истории конкретной заявки:
--
-- SELECT *
-- FROM application_status_history
-- WHERE application_id = :applicationId
-- ORDER BY created_at;

CREATE INDEX idx_application_status_history_application
    ON application_status_history (application_id, created_at);