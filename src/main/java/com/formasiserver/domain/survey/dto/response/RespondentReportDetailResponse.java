package com.formasiserver.domain.survey.dto.response;

import com.formasiserver.domain.survey.entity.Report.Status;
import com.formasiserver.domain.survey.entity.ReportReason;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

@Schema(description = "응답자 본인에게 공개되는 회수 내역")
public record RespondentReportDetailResponse(
        long reportId,
        @Schema(description = "신고 처리 상태(RECLAIMED 또는 CANCELED)", example = "RECLAIMED") Status status,
        @Schema(description = "신고 접수 시각") Instant reportedAt,
        String surveyTitle,
        @Schema(description = "신고 대상 응답의 제출 시각") Instant submittedAt,
        @Schema(description = "최초 회수 처리에서 회수된 도움 시간(분)") int reclaimedMinutes,
        ReportReason reason,
        @Schema(description = "운영진이 최초 회수 처리에서 작성한 설명") @Nullable String explanation
) {
}
