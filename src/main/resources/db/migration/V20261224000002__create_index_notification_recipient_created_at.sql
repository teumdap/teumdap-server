CREATE INDEX IF NOT EXISTS ix_notification_recipient_created_at
    ON notification (recipient_id, created_at DESC, id DESC);
