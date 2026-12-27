package com.formasiserver.domain.survey.dto.response;

import com.formasiserver.domain.survey.entity.SurveyResponseStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

@Schema(description = "응답 인증 제출 결과, 도움 시간 잔액, 계정의 확정 응답 수")
public record SurveySubmitResponse(
        @Schema(description = "제출한 응답 ID", example = "123") long responseId,
        @Schema(description = "인증 확정(`CONFIRMED`) 또는 불인정(`REJECTED`)", example = "REJECTED")
        SurveyResponseStatus status,
        @Schema(description = "인증 제출 시각", example = "2026-12-04T15:12:00Z") Instant submittedAt,
        @Schema(description = "지급한 도움 시간(분). 불인정이면 0입니다.", example = "0") int paidMinutes,
        @Schema(description = "현재 도움 시간 잔액(분)", example = "40") long balanceMinutes,
        @Schema(description = "자리 부족 또는 슬롯 만료로 불인정되면 `SLOT_UNAVAILABLE`, 확정되면 null",
                example = "SLOT_UNAVAILABLE")
        @Nullable RejectionReason rejectionReason,
        @Schema(description = "조회 시점에 계정이 보유한 모든 설문 유형의 CONFIRMED 응답 수", example = "1")
        long confirmedResponseCount
) {
    public enum RejectionReason {
        SLOT_UNAVAILABLE
    }
}
