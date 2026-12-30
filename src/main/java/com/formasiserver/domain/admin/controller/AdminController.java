package com.formasiserver.domain.admin.controller;

import com.formasiserver.domain.admin.dto.request.AdminReportCancelRequest;
import com.formasiserver.domain.admin.dto.request.AdminReportDecisionRequest;
import com.formasiserver.domain.admin.dto.request.AdminReportFilter;
import com.formasiserver.domain.admin.dto.request.AdminSeedResponseReclaimRequest;
import com.formasiserver.domain.admin.dto.request.AdminSeedSurveyCreateRequest;
import com.formasiserver.domain.admin.dto.request.AdminSurveyDurationMeasurementRequest;
import com.formasiserver.domain.admin.dto.request.AdminTablePageRequest;
import com.formasiserver.domain.admin.dto.response.AdminHelpTimeSummaryResponse;
import com.formasiserver.domain.admin.dto.response.AdminHelpTimeTransactionListResponse;
import com.formasiserver.domain.admin.dto.response.AdminReportDecisionResponse;
import com.formasiserver.domain.admin.dto.response.AdminReportDetailResponse;
import com.formasiserver.domain.admin.dto.response.AdminReportListResponse;
import com.formasiserver.domain.admin.dto.response.AdminSeedSurveyCreateResponse;
import com.formasiserver.domain.admin.dto.response.AdminSeedSurveyListResponse;
import com.formasiserver.domain.admin.dto.response.AdminSeedSurveyResponsesResponse;
import com.formasiserver.domain.admin.dto.response.AdminSurveyDurationListResponse;
import com.formasiserver.domain.admin.dto.response.AdminSurveyRecruitmentListResponse;
import com.formasiserver.domain.admin.dto.response.AdminSurveyRecruitmentSummaryResponse;
import com.formasiserver.domain.admin.service.AdminService;
import com.formasiserver.domain.auth.security.AuthenticatedUser;
import com.formasiserver.domain.survey.dto.response.SurveyCloseResponse;
import com.formasiserver.domain.survey.dto.response.SurveyScreenshotAccessResponse;
import com.formasiserver.domain.survey.service.SurveyService;
import com.formasiserver.domain.user.entity.UserStatus;
import com.formasiserver.global.exception.ApiException;
import com.formasiserver.global.exception.ErrorCode;
import com.formasiserver.global.response.BaseResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/admin")
public class AdminController implements AdminApi {

    private final AdminService adminService;
    private final SurveyService surveyService;

    @Override
    @GetMapping("/help-time/summary")
    public ResponseEntity<BaseResponse<AdminHelpTimeSummaryResponse>> helpTimeSummary() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(BaseResponse.success(adminService.getHelpTimeSummary()));
    }

    @Override
    @GetMapping("/help-time/transactions")
    public ResponseEntity<BaseResponse<AdminHelpTimeTransactionListResponse>> listHelpTimeTransactions(
            @RequestParam(name = "keyword", defaultValue = "") String keyword,
            @RequestParam(name = "page", defaultValue = "0") int page,
            @RequestParam(name = "size", defaultValue = "20") int size,
            @RequestParam(name = "all", defaultValue = "false") boolean all) {
        Pageable pageable = new AdminTablePageRequest(page, size, all).toPageable();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(BaseResponse.success(adminService.findHelpTimeTransactions(keyword, pageable)));
    }

    @Override
    @PostMapping("/seed-surveys")
    @ResponseStatus(HttpStatus.CREATED)
    public BaseResponse<AdminSeedSurveyCreateResponse> registerSeedSurvey(
            @AuthenticationPrincipal AuthenticatedUser principal,
            @Valid @RequestBody AdminSeedSurveyCreateRequest request) {
        var result = surveyService.registerSeedSurvey(principal.userId(), request.surveyType(), request.survey());
        return BaseResponse.success(new AdminSeedSurveyCreateResponse(result.surveyId(), request.surveyType(),
                result.status(), result.chargedMinutes(), result.balanceAfter()));
    }

    @Override
    @GetMapping("/seed-surveys")
    public ResponseEntity<BaseResponse<AdminSeedSurveyListResponse>> listSeedSurveys(
            @RequestParam(name = "keyword", defaultValue = "") String keyword,
            @RequestParam(name = "page", defaultValue = "0") int page,
            @RequestParam(name = "size", defaultValue = "20") int size,
            @RequestParam(name = "all", defaultValue = "false") boolean all) {
        Pageable pageable = new AdminTablePageRequest(page, size, all).toPageable();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(BaseResponse.success(surveyService.findSeedSurveys(keyword, pageable)));
    }

    @Override
    @GetMapping("/survey-durations")
    public ResponseEntity<BaseResponse<AdminSurveyDurationListResponse>> listSurveyDurations(
            @AuthenticationPrincipal AuthenticatedUser principal,
            @RequestParam(name = "keyword", defaultValue = "") String keyword,
            @RequestParam(name = "longOnly", defaultValue = "false") boolean longOnly,
            @RequestParam(name = "page", defaultValue = "0") int page,
            @RequestParam(name = "size", defaultValue = "20") int size,
            @RequestParam(name = "all", defaultValue = "false") boolean all) {
        Pageable pageable = new AdminTablePageRequest(page, size, all).toPageable();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(BaseResponse.success(adminService.findSurveyDurations(principal.userId(), keyword, longOnly, pageable)));
    }

    @Override
    @GetMapping("/survey-recruitment/summary")
    public ResponseEntity<BaseResponse<AdminSurveyRecruitmentSummaryResponse>> surveyRecruitmentSummary() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(BaseResponse.success(adminService.getSurveyRecruitmentSummary()));
    }

    @Override
    @GetMapping("/survey-recruitment")
    public ResponseEntity<BaseResponse<AdminSurveyRecruitmentListResponse>> listSurveyRecruitment(
            @RequestParam(name = "keyword", defaultValue = "") String keyword,
            @RequestParam(name = "missedOnly", defaultValue = "false") boolean missedOnly,
            @RequestParam(name = "page", defaultValue = "0") int page,
            @RequestParam(name = "size", defaultValue = "20") int size,
            @RequestParam(name = "all", defaultValue = "false") boolean all) {
        Pageable pageable = new AdminTablePageRequest(page, size, all).toPageable();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(BaseResponse.success(adminService.findSurveyRecruitment(keyword, missedOnly, pageable)));
    }

    @Override
    @PutMapping("/survey-durations/{surveyId}/measurement")
    public ResponseEntity<Void> saveSurveyDurationMeasurement(@AuthenticationPrincipal AuthenticatedUser principal,
            @PathVariable("surveyId") long surveyId, @Valid @RequestBody AdminSurveyDurationMeasurementRequest request) {
        if (principal.status() != UserStatus.ACTIVE) {
            throw new ApiException(ErrorCode.FORBIDDEN);
        }
        adminService.saveSurveyDurationMeasurement(surveyId, principal.userId(), request.measuredMinutes().intValueExact());
        return ResponseEntity.noContent().build();
    }

    @Override
    @PostMapping("/seed-surveys/{surveyId}/close")
    public BaseResponse<SurveyCloseResponse> closeSeedSurvey(@AuthenticationPrincipal AuthenticatedUser principal,
            @PathVariable("surveyId") long surveyId) {
        return BaseResponse.success(surveyService.closeSeedSurvey(surveyId, principal.userId()));
    }

    @Override
    @GetMapping("/seed-surveys/{surveyId}/responses")
    public ResponseEntity<BaseResponse<AdminSeedSurveyResponsesResponse>> listSeedResponses(
            @PathVariable("surveyId") long surveyId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(BaseResponse.success(surveyService.findSeedResponses(surveyId)));
    }

    @Override
    @GetMapping("/seed-surveys/{surveyId}/responses/{responseId}/screenshot")
    public ResponseEntity<BaseResponse<SurveyScreenshotAccessResponse>> seedResponseScreenshot(
            @PathVariable("surveyId") long surveyId, @PathVariable("responseId") long responseId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(BaseResponse.success(surveyService.getSeedResponseScreenshot(surveyId, responseId)));
    }

    @Override
    @PostMapping("/seed-surveys/{surveyId}/responses/{responseId}/reclaim")
    public ResponseEntity<BaseResponse<AdminReportDecisionResponse>> reclaimSeedResponse(
            @AuthenticationPrincipal AuthenticatedUser principal, @PathVariable("surveyId") long surveyId,
            @PathVariable("responseId") long responseId, @Valid @RequestBody AdminSeedResponseReclaimRequest request) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(BaseResponse.success(adminService.reclaimSeedResponse(surveyId, responseId, principal.userId(),
                        request.reason())));
    }

    @Override
    @GetMapping("/reports")
    public ResponseEntity<BaseResponse<AdminReportListResponse>> listReports(
            @RequestParam(name = "status", defaultValue = "ALL") AdminReportFilter status,
            @RequestParam(name = "keyword", defaultValue = "") String keyword,
            @RequestParam(name = "page", defaultValue = "0") int page,
            @RequestParam(name = "size", defaultValue = "20") int size,
            @RequestParam(name = "all", defaultValue = "false") boolean all) {
        Pageable pageable = new AdminTablePageRequest(page, size, all).toPageable();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(BaseResponse.success(adminService.findReports(status, keyword, pageable)));
    }

    @Override
    @GetMapping("/reports/{reportId}")
    public ResponseEntity<BaseResponse<AdminReportDetailResponse>> reportDetail(@PathVariable("reportId") long reportId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(BaseResponse.success(adminService.findDetail(reportId)));
    }

    @Override
    @PostMapping("/reports/{reportId}/decision")
    public ResponseEntity<BaseResponse<AdminReportDecisionResponse>> decideReport(
            @AuthenticationPrincipal AuthenticatedUser principal, @PathVariable("reportId") long reportId,
            @Valid @RequestBody AdminReportDecisionRequest request) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(BaseResponse.success(adminService.decideReport(reportId, principal.userId(), request)));
    }

    @Override
    @PostMapping("/reports/{reportId}/cancel")
    public ResponseEntity<BaseResponse<AdminReportDecisionResponse>> cancelReport(
            @AuthenticationPrincipal AuthenticatedUser principal, @PathVariable("reportId") long reportId,
            @Valid @RequestBody AdminReportCancelRequest request) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(BaseResponse.success(adminService.cancelReport(reportId, principal.userId(), request)));
    }
}
