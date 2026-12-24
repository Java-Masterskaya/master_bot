-- =============================================================================
-- V8__create_evaluation_results.sql
--
-- Результаты обработки заданий оценки.
--
-- Каждому заданию evaluation_jobs соответствует не более одной записи.
-- Результат сохраняется целиком в JSONB (result_payload) в формате
-- eval.results.v1.json.
--
-- Это позволяет сохранять исходную структуру контракта без необходимости
-- изменять схему БД при добавлении новых полей в JSON Schema.
-- =============================================================================

CREATE TABLE evaluation_results (

    -- Идентификатор задания оценки.
    -- Одновременно первичный ключ и внешний ключ на evaluation_jobs:
    -- один результат на одно задание.
    -- При удалении задания результат также удаляется.
    job_id UUID PRIMARY KEY
        REFERENCES evaluation_jobs(id) ON DELETE CASCADE,

    -- Полный JSON-результат оценки.
    -- Соответствует контракту eval.results.v1.json.
    result_payload JSONB NOT NULL,

    -- Время сохранения результата оценки.
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    -- Результат должен быть JSON-объектом.
    CONSTRAINT chk_evaluation_results_payload_object
        CHECK (jsonb_typeof(result_payload) = 'object')
);