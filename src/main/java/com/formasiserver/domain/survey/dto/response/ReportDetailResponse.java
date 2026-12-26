package com.formasiserver.domain.survey.dto.response;

import com.formasiserver.domain.survey.entity.Report.Status;
import com.formasiserver.domain.survey.entity.ReportReason;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;

@Schema(description = "설문 등록자가 조회하는 신고 상세 내역")
public record ReportDetailResponse(
        long reportId,
        @Schema(description = "신고 처리 상태", example = "PENDING_REVIEW") Status status,
        @Schema(description = "신고 접수 시각") Instant reportedAt,
        long surveyId,
        String surveyTitle,
        long responseId,
        @Schema(description = "신고 대상 응답자 닉네임") String nickname,
        @Schema(description = "신고 대상 응답의 제출 시각") Instant submittedAt,
        @Schema(description = "회수 시 등록자에게 최초 반환된 도움 시간(분). 반환 완료 및 신고 취소 상태에서 제공")
        @Nullable Integer reclaimedMinutes,
        @Schema(description = "취소할 때 등록자에게 차감한 도움 시간(분). 운영 계정에서 복구하면 0, 취소 차감 기록이 없으면 null")
        @Nullable Integer reporterDebitedMinutes,
        ReportReason reason,
        @Schema(description = "기타(OTHER) 사유의 직접 입력 내용") @Nullable String reasonOther,
        @Schema(description = "선택 상세 설명") @Nullable String details,
        @Schema(description = "등록자가 첨부한 신고 증거 이미지 목록") List<EvidenceImage> evidenceImages
) {

    public record EvidenceImage(
            @Schema(description = "증거 이미지 조회용 S3 서명 URL") String url,
            @Schema(description = "URL 만료 시각") Instant expiresAt
    ) {
    }
}
