ALTER TABLE users
    ADD COLUMN IF NOT EXISTS notification_settings_revision BIGINT NOT NULL DEFAULT 0;
