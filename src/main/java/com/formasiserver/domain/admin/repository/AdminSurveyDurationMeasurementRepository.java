package com.formasiserver.domain.admin.repository;

import com.formasiserver.domain.admin.entity.AdminSurveyDurationMeasurement;
import com.formasiserver.domain.admin.entity.AdminSurveyDurationMeasurement.Key;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

public interface AdminSurveyDurationMeasurementRepository extends Repository<AdminSurveyDurationMeasurement, Key> {

    int SURVEY_ID_BATCH_SIZE = 10_000;

    @Modifying(flushAutomatically = true)
    @Query(value = """
            insert into admin_survey_duration_measurement as measurement (survey_id, admin_user_id, measured_minutes)
            select id, :adminUserId, :measuredMinutes from survey where id = :surveyId
            on conflict (survey_id, admin_user_id) do update
            set measured_minutes = excluded.measured_minutes,
                updated_at = greatest(clock_timestamp(), measurement.updated_at + interval '1 microsecond')
            """, nativeQuery = true)
    int upsert(long surveyId, UUID adminUserId, int measuredMinutes);

    List<Measurement> findBySurveyIdInOrderBySurveyIdAscAdminUserIdAsc(List<Long> surveyIds);

    default List<Measurement> findBySurveyIds(List<Long> surveyIds) {
        List<Measurement> measurements = new ArrayList<>();
        for (int from = 0; from < surveyIds.size(); from += SURVEY_ID_BATCH_SIZE) {
            int to = Math.min(from + SURVEY_ID_BATCH_SIZE, surveyIds.size());
            measurements.addAll(findBySurveyIdInOrderBySurveyIdAscAdminUserIdAsc(surveyIds.subList(from, to)));
        }
        return measurements;
    }

    record Measurement(long surveyId, UUID adminUserId, int measuredMinutes) {
    }
}
