CREATE UNIQUE INDEX IF NOT EXISTS ux_time_transfer_response_report_cancel
    ON time_transfer (response_id) WHERE type = 'SURVEY_REPORT_CANCELED';
