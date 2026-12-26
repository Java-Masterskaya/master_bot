-- =============================================================================
-- V10__create_button_payloads.sql
--
-- Полные данные кнопки, адресованные конкретному каналу и чату.
--
-- Используется, когда callback_data кнопки мессенджера ограничен по размеру
-- и не может содержать весь payload. В кнопке передаётся короткий token,
-- а полные данные хранятся здесь и привязываются к каналу и чату.
--
-- Токен уникален (PRIMARY KEY) и ограничен по длине.
-- payload хранится как JSONB-объект.
-- =============================================================================

CREATE TABLE button_payloads (
    token VARCHAR(64) PRIMARY KEY,
    channel VARCHAR(50) NOT NULL,
    payload JSONB NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT button_payloads_token_length CHECK (octet_length(token) BETWEEN 1 AND 64),
    CONSTRAINT button_payloads_payload_object CHECK (jsonb_typeof(payload) = 'object')
);

-- Индекс для периодического удаления устаревших данных кнопок.
--
-- Типичный запрос очистки:
--
--   DELETE FROM button_payloads
--   WHERE created_at < NOW() - INTERVAL '...';
--
-- Индекс по created_at ускоряет выборку устаревших записей
-- без полного сканирования таблицы.

CREATE INDEX idx_button_payloads_created_at ON button_payloads (created_at);