CREATE INDEX IF NOT EXISTS idx_web_push_delivery_due
    ON web_push_delivery (COALESCE(available_at, created_at), id)
    WHERE status = 'PENDING' OR (status = 'ATTEMPTED' AND available_at IS NOT NULL);
