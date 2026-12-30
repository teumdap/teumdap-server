package com.formasiserver.domain.admin.dto.response;

import com.formasiserver.domain.survey.entity.PerceivedDuration;
import com.formasiserver.domain.survey.entity.SurveyType;
import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

public record AdminSurveyDurationListResponse(List<Item> content, boolean hasNext, List<AdminColumn> adminColumns) {

    @Schema(name = "AdminSurveyDurationListItem")
    public record Item(
            long surveyId,
            SurveyType surveyType,
            String title,
            @Schema(description = "등록자 닉네임. 탈퇴한 등록자는 '탈퇴한 사용자'로 표시합니다.")
            @Nullable String registrantNickname,
            int durationMinutes,
            @Schema(description = "확정 응답의 실측 슬롯 소요 시간 평균(분). 실측값이 없으면 null입니다.")
            @Nullable BigDecimal averageActualMinutes,
            long perceivedResponseCount,
            List<Distribution> distribution,
            @Schema(description = "훨씬 길어요와 약간 길어요의 합계 비율(0~100). 체감 응답이 없으면 null입니다.")
            @Nullable BigDecimal longPercentage,
            @Schema(description = "반올림 전 길어요 비율이 30% 이상이면 true입니다.")
            boolean longThresholdMet,
            @Schema(description = "현재 활동 중인 운영진이 입력한 값입니다. 값이 없는 칸은 포함하지 않습니다.")
            List<AdminMeasurement> adminMeasurements,
            @Schema(description = "저장된 모든 운영진 측정값의 평균(분). 입력값이 없으면 null입니다.")
            @Nullable BigDecimal averageAdminMeasuredMinutes,
            @Schema(description = "운영진이 한 명 이상 측정값을 저장했으면 true입니다.")
            boolean reviewed
    ) {
    }

    public record Distribution(
            PerceivedDuration perceivedDuration,
            long count,
            @Schema(description = "선택지 비율(0~100). 체감 응답이 없으면 null입니다.")
            @Nullable BigDecimal percentage
    ) {
    }

    public record AdminColumn(UUID adminUserId, @Nullable String nickname, boolean editable) {
    }

    public record AdminMeasurement(UUID adminUserId, int measuredMinutes) {
    }
}
