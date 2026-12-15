-- Полные данные кнопки адресованы конкретному каналу и чату.
CREATE TABLE button_payloads (
    token VARCHAR(64) PRIMARY KEY,
    channel VARCHAR(50) NOT NULL,
    payload JSONB NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT button_payloads_token_length CHECK (octet_length(token) BETWEEN 1 AND 64),
    CONSTRAINT button_payloads_payload_object CHECK (jsonb_typeof(payload) = 'object')
);
