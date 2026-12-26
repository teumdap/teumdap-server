ALTER TABLE web_push_registration
    ADD COLUMN IF NOT EXISTS disabled_at TIMESTAMPTZ;
