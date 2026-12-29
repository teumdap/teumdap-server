package com.formasiserver.domain.admin.dto.response;

import com.formasiserver.domain.survey.entity.PerceivedDuration;
import com.formasiserver.domain.survey.entity.SurveyType;
import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.util.List;
import org.jspecify.annotations.Nullable;

public record AdminSurveyDurationListResponse(List<Item> content, boolean hasNext) {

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
            boolean longThresholdMet
    ) {
    }

    public record Distribution(
            PerceivedDuration perceivedDuration,
            long count,
            @Schema(description = "선택지 비율(0~100). 체감 응답이 없으면 null입니다.")
            @Nullable BigDecimal percentage
    ) {
    }
}
