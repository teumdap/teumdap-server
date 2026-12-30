package com.formasiserver.domain.admin.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.math.BigDecimal;

public record AdminSurveyDurationMeasurementRequest(
        @Schema(type = "integer", description = "운영진이 직접 잰 소요 시간(분)", minimum = "1", maximum = "2147483647")
        @NotNull @Positive @Digits(integer = 10, fraction = 0) @DecimalMax("2147483647") BigDecimal measuredMinutes
) {
}
