CREATE UNIQUE INDEX IF NOT EXISTS ux_notification_event
    ON notification (recipient_id, type, event_key);
