package com.formasiserver.domain.admin.dto.response;

import com.formasiserver.domain.survey.entity.SurveyStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

public record AdminSurveyRecruitmentListResponse(List<Item> content, boolean hasNext) {

    @Schema(name = "AdminSurveyRecruitmentListItem")
    public record Item(
            long surveyId,
            String title,
            String externalUrl,
            @Nullable String registrantNickname,
            OffsetDateTime createdAt,
            SurveyStatus status,
            int durationMinutes,
            Target target,
            @Nullable Integer initialTargetCount,
            int targetCount,
            boolean targetIncreased,
            long confirmedCount,
            long inProgressCount,
            long expiredCount,
            long rejectedCount,
            @Schema(description = "등록부터 최초 목표의 90%에 도달하기까지 걸린 초. 도달 기록이 없으면 null입니다.")
            @Nullable Long timeToReach90Seconds,
            @Schema(description = "등록 후 7일이 지났고, 최초 목표의 90%를 기한 안에 채우지 못하면 true입니다.")
            boolean missedTarget,
            @Nullable OffsetDateTime closedAt,
            boolean hasReward,
            @Nullable String rewardDescription,
            @Schema(description = "운영진이 확인한 설문의 길어요 응답 비율(0~100). 체감 응답이 없거나 확인 전이면 null입니다.")
            @Nullable BigDecimal longPercentage,
            boolean longThresholdMet
    ) {
    }

    public record Target(
            @Nullable Integer minAge,
            @Nullable Integer maxAge,
            Map<String, List<String>> conditions,
            @Nullable String description
    ) {
    }
}
