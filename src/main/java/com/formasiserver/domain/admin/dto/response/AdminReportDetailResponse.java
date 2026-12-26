package com.formasiserver.domain.admin.dto.response;

import com.formasiserver.domain.admin.dto.response.AdminReportListResponse.Item;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

public record AdminReportDetailResponse(
        Item report,
        long responseId,
        @Nullable Instant submittedAt,
        int durationMinutes,
        String externalUrl,
        @Nullable Integer minAge,
        @Nullable Integer maxAge,
        @Schema(example = "{\"GENDER\":[\"FEMALE\"],\"REGION\":[\"SEOUL\"]}")
        Map<String, List<String>> targetConditions,
        @Nullable String targetDescription,
        @Nullable String rewardDescription,
        @Nullable Long actualDurationSeconds,
        @Nullable String reasonOther,
        @Nullable String details,
        List<ImageAccess> evidenceImages,
        @Nullable ImageAccess responseScreenshot,
        @Nullable Integer reclaimableMinutes,
        @Nullable Processing processing
) {

    public record ImageAccess(String url, Instant expiresAt) {
    }

    public record Processing(
            @Nullable UUID processedBy,
            @Nullable String processedByNickname,
            @Nullable Instant processedAt,
            @Nullable Integer reclaimedMinutes,
            @Nullable String reclaimExplanation,
            boolean returnedToReporter,
            @Nullable UUID canceledBy,
            @Nullable Instant canceledAt,
            @Schema(description = "취소할 때 등록자에게 차감한 도움 시간(분). 운영 계정에서 복구하면 0, 취소 차감 기록이 없으면 null")
            @Nullable Integer reporterDebitedMinutes
    ) {
    }
}
