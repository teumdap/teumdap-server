package com.formasiserver.domain.admin.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.util.List;
import org.jspecify.annotations.Nullable;

public record AdminSurveyRecruitmentSummaryResponse(
        @Schema(description = "7일 안에 최초 목표의 90%를 채운 설문 비율. 출시일이 미설정이면 null입니다.")
        @Nullable OfficialResult officialResult,
        @Schema(description = "3일·5일·7일 순서의 모집률. 출시일이 미설정이면 null입니다.")
        @Nullable List<RecruitmentRate> recruitmentRates
) {

    public record OfficialResult(
            long achievedCount,
            long eligibleCount,
            @Nullable BigDecimal percentage,
            int thresholdPercentage,
            @Nullable Boolean thresholdMet
    ) {
    }

    public record RecruitmentRate(
            int days,
            int sampleCount,
            @Nullable BigDecimal averagePercentage,
            @Nullable BigDecimal medianPercentage
    ) {
    }
}
