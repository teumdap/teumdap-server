package com.formasiserver.domain.survey.entity;

import com.formasiserver.global.entity.BaseTimeEntity;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

@Getter
@Entity
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Table(name = "report")
public class Report extends BaseTimeEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "survey_response_id", nullable = false)
    private SurveyResponse surveyResponse;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private ReportReason reason;

    @Column(name = "reason_other", nullable = true, length = 250)
    private String reasonOther;

    @Column(nullable = true, length = 250)
    private String details;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Status status;

    @Column(name = "processed_by", nullable = true)
    private UUID processedBy;

    @Column(name = "processed_at")
    private Instant processedAt;

    @Column(name = "canceled_at")
    private Instant canceledAt;

    @Nullable
    @Column(name = "canceled_by")
    private UUID canceledBy;

    @Nullable
    @Column(name = "reporter_debited_minutes")
    private Integer reporterDebitedMinutes;

    @Column(name = "reclaim_explanation", length = 250)
    private String reclaimExplanation;

    @OneToMany(mappedBy = "report", cascade = CascadeType.PERSIST)
    @OrderBy("id ASC")
    private List<ReportEvidence> evidence = new ArrayList<>();

    public static Report submit(SurveyResponse response, ReportReason reason, @Nullable String reasonOther,
            @Nullable String details, List<String> evidenceKeys) {
        Report report = new Report();
        report.surveyResponse = response;
        report.reason = reason;
        report.reasonOther = reasonOther;
        report.details = details;
        report.status = Status.PENDING_REVIEW;
        evidenceKeys.forEach(key -> report.evidence.add(new ReportEvidence(report, key)));
        return report;
    }

    public void reclaim(UUID adminId, Instant now, @Nullable String explanation) {
        this.status = Status.RECLAIMED;
        this.processedBy = adminId;
        this.processedAt = now;
        this.reclaimExplanation = explanation;
    }

    public void reject(UUID adminId, Instant now) {
        this.status = Status.REJECTED;
        this.processedBy = adminId;
        this.processedAt = now;
    }

    public void cancel(UUID adminId, Instant now, int reporterDebitedMinutes) {
        this.status = Status.CANCELED;
        this.canceledBy = adminId;
        this.canceledAt = now;
        this.reporterDebitedMinutes = reporterDebitedMinutes;
    }

    @Nullable
    public Integer getReclaimedMinutes() {
        return (status == Status.RECLAIMED || status == Status.CANCELED) ? surveyResponse.getPaidMinutes() : null;
    }

    @Schema(name = "ReportStatus", enumAsRef = true, description = """
            신고 처리 상태와 화면 표시 문구

            - `PENDING_REVIEW` 확인 대기
            - `RECLAIMED` 등록자에게는 반환 완료, 응답자에게는 회수
            - `REJECTED` 반려
            - `CANCELED` 신고 취소

            신고는 `PENDING_REVIEW`로 접수되고 운영진이 회수하거나 반려합니다.
            """)
    public enum Status {
        PENDING_REVIEW,
        RECLAIMED,
        REJECTED,
        CANCELED
    }
}
