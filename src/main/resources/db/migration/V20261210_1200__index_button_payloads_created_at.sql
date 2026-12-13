-- Индекс для периодического удаления устаревших данных кнопок.
CREATE INDEX idx_button_payloads_created_at ON button_payloads (created_at);
