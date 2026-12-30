package com.formasiserver.domain.admin.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "admin_survey_duration_measurement")
@IdClass(AdminSurveyDurationMeasurement.Key.class)
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AdminSurveyDurationMeasurement {

    @Id
    @Column(name = "survey_id", nullable = false)
    private long surveyId;

    @Id
    @Column(name = "admin_user_id", nullable = false)
    private UUID adminUserId;

    @Column(name = "measured_minutes", nullable = false)
    private int measuredMinutes;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    public record Key(long surveyId, UUID adminUserId) {
    }
}
