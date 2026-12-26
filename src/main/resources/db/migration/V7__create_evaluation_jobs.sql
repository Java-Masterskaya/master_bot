-- =============================================================================
-- V7__create_evaluation_jobs.sql
--
-- Очередь фоновых задач асинхронной оценки заявок.
--
-- Поддерживаемые состояния:
--   PENDING   — ожидает первой обработки;
--   RUNNING   — захвачено воркером и обрабатывается;
--   RETRY     — предыдущая попытка завершилась ошибкой,
--               ожидается время следующей попытки;
--   COMPLETED — успешно завершено;
--   FAILED    — попытки исчерпаны, автоматическая обработка прекращена.
--
-- Нормальный жизненный цикл:
--   PENDING -> RUNNING -> COMPLETED
--                      -> RETRY -> RUNNING -> ...
--                               -> FAILED
--
-- ВАЖНО ДЛЯ ВОРКЕРА:
--   1. Выбор задания с FOR UPDATE SKIP LOCKED и перевод в RUNNING
--      выполняются в одной короткой транзакции.
--   2. В этой же транзакции увеличивается attempts и заполняются
--      locked_at / locked_by.
--   3. После commit выполняется длительная бизнес-обработка.
--   4. Результат сохраняется отдельной короткой транзакцией.
--   5. При сбое RUNNING-задача восстанавливается по locked_at.
--
-- SKIP LOCKED не обеспечивает exactly-once выполнение. Если процесс
-- завершится после внешнего эффекта, но до фиксации COMPLETED,
-- задача может быть выполнена повторно.
-- =============================================================================

CREATE TABLE evaluation_jobs (

    -- Уникальный идентификатор задания.
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    -- Заявка, для которой выполняется оценка.
    -- При удалении заявки задание также удаляется.
    application_id UUID NOT NULL
        REFERENCES applications(id) ON DELETE CASCADE,

    -- Текущее состояние задания.
    status VARCHAR(50) NOT NULL DEFAULT 'PENDING',

    -- Количество начатых попыток.
    -- Увеличивается при захвате задания, а не после его завершения.
    attempts INTEGER NOT NULL DEFAULT 0,

    -- Максимальное число попыток. По умолчанию — три.
    max_attempts INTEGER NOT NULL DEFAULT 3,

    -- Самый ранний момент, когда задание разрешено захватить.
    next_attempt_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    -- Время начала последней попытки обработки.
    started_at TIMESTAMPTZ,

    -- Время захвата задания текущим воркером.
    -- Используется для поиска зависших RUNNING-заданий.
    locked_at TIMESTAMPTZ,

    -- Идентификатор экземпляра приложения, захватившего задание.
    -- Например: masterbot-worker-1.
    locked_by VARCHAR(100),

    -- Текст последней ошибки.
    last_error TEXT,

    -- Исходный JSON-запрос на оценку заявки.
    -- Соответствует контракту eval.requests.v1.json.
    request_payload JSONB NOT NULL,

    -- Время создания задания.
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    -- Время последнего изменения задания.
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    -- Время успешного завершения. Заполняется только для COMPLETED.
    completed_at TIMESTAMPTZ,

    CONSTRAINT chk_evaluation_jobs_attempts
        CHECK (attempts >= 0),

    CONSTRAINT chk_evaluation_jobs_max_attempts
        CHECK (max_attempts > 0),

    CONSTRAINT chk_evaluation_jobs_attempts_limit
        CHECK (attempts <= max_attempts),

    CONSTRAINT chk_evaluation_jobs_status
        CHECK (
            status IN (
                'PENDING',
                'RUNNING',
                'RETRY',
                'COMPLETED',
                'FAILED'
            )
        ),

    -- Захваченное задание должно иметь обе отметки владельца.
    CONSTRAINT chk_evaluation_jobs_lock_fields
        CHECK (
            (status = 'RUNNING' AND locked_at IS NOT NULL AND locked_by IS NOT NULL)
            OR
            (status <> 'RUNNING' AND locked_at IS NULL AND locked_by IS NULL)
        ),

    -- completed_at заполнен тогда и только тогда, когда задание завершено.
    CONSTRAINT chk_evaluation_jobs_completed_at
        CHECK (
            (status = 'COMPLETED' AND completed_at IS NOT NULL)
            OR
            (status <> 'COMPLETED' AND completed_at IS NULL)
        ),

    -- request_payload должен быть JSON-объектом.
    CONSTRAINT chk_evaluation_jobs_request_payload_object
        CHECK (jsonb_typeof(request_payload) = 'object')
);


-- -----------------------------------------------------------------------------
-- Индекс 1. Задания, готовые к обработке
-- -----------------------------------------------------------------------------
--
-- Поддерживает выборку PENDING/RETRY-заданий, время запуска которых наступило.
--
-- Пример запроса захвата (LIMIT располагается перед locking clause):
--
-- SELECT id
-- FROM evaluation_jobs
-- WHERE status IN ('PENDING', 'RETRY')
--   AND next_attempt_at <= NOW()
--   AND attempts < max_attempts
-- ORDER BY next_attempt_at, created_at
-- LIMIT 10
-- FOR UPDATE SKIP LOCKED;
--
-- Условие attempts < max_attempts оставлено в запросе, а не в индексе:
-- оно зависит от значения строки и не должно подменять перевод
-- исчерпавших лимит заданий в FAILED.
CREATE INDEX idx_evaluation_jobs_pending
    ON evaluation_jobs (next_attempt_at, created_at)
    WHERE status IN ('PENDING', 'RETRY');


-- -----------------------------------------------------------------------------
-- Индекс 2. Поиск зависших заданий в RUNNING
-- -----------------------------------------------------------------------------
--
-- Поддерживает периодическую проверку заданий, захваченных слишком давно.
--
-- Пример условия:
--   status = 'RUNNING'
--   AND locked_at < NOW() - INTERVAL '10 minutes'
--
-- Восстановление должно быть конкурентно-безопасным: выбирать строки
-- через FOR UPDATE SKIP LOCKED и менять статус в той же транзакции.
-- При возврате в RETRY/FAILED необходимо очистить locked_at и locked_by.
CREATE INDEX idx_evaluation_jobs_running_locked_at
    ON evaluation_jobs (locked_at)
    WHERE status = 'RUNNING';


-- -----------------------------------------------------------------------------
-- Индекс 3. Не более одного активного задания на заявку
-- -----------------------------------------------------------------------------
--
-- Активными считаются PENDING, RUNNING и RETRY.
-- Для одной заявки может существовать не более одного такого задания.
--
-- COMPLETED и FAILED не входят в индекс, поэтому после завершения
-- предыдущего задания можно создать новое.
CREATE UNIQUE INDEX uq_evaluation_jobs_active_application
    ON evaluation_jobs (application_id)
    WHERE status IN ('PENDING', 'RUNNING', 'RETRY');