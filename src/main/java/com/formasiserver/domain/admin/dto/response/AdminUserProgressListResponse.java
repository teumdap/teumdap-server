package com.formasiserver.domain.admin.dto.response;

import com.formasiserver.domain.admin.dto.BlockedStage;
import com.formasiserver.domain.user.entity.UserStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

public record AdminUserProgressListResponse(List<Item> content, boolean hasNext) {

    @Schema(name = "AdminUserProgressListItem")
    public record Item(
            UUID userId,
            UserStatus status,
            @Nullable String nickname,
            Instant signedUpAt,
            @Nullable Instant profileCreatedAt,
            @Nullable Instant bonusGrantedAt,
            @Nullable Instant firstConfirmedAt,
            @Nullable Instant firstSurveyAt,
            @Nullable Instant firstReachedAt,
            @Nullable Instant lastActivityAt,
            long balanceMinutes,
            long confirmedCount,
            long surveyCount,
            @Schema(description = "일시가 비어 있는 첫 단계. 모든 단계를 완료했으면 null입니다.")
            @Nullable BlockedStage blockedStage,
            @Schema(description = "한국 날짜 기준 남은 혜택 유효 일수. 현재 사용할 혜택이 없으면 null입니다.")
            @Nullable Integer bonusRemainingDays
    ) {
    }
}
