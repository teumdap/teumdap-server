CREATE TABLE IF NOT EXISTS admin_survey_duration_measurement (
    survey_id BIGINT NOT NULL REFERENCES survey (id),
    admin_user_id UUID NOT NULL REFERENCES users (user_id),
    measured_minutes INTEGER NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (survey_id, admin_user_id),
    CONSTRAINT ck_admin_survey_duration_measured_minutes CHECK (measured_minutes > 0)
);
