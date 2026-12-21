-- Generic payload для событий, которые доставляются не в мессенджеры,
-- а во внешние системы, например NATS JetStream.
ALTER TABLE outbox
    ADD COLUMN payload JSONB;

-- Для payload-событий адресат мессенджера и текст сообщения не нужны.
ALTER TABLE outbox
    ALTER COLUMN channel DROP NOT NULL,
    ALTER COLUMN recipient DROP NOT NULL,
    ALTER COLUMN text DROP NOT NULL;

-- У каждой записи должен быть либо payload, либо набор полей сообщения.
ALTER TABLE outbox
    ADD CONSTRAINT outbox_delivery_data_check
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
    );