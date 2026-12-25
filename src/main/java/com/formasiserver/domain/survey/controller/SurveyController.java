package com.formasiserver.domain.survey.controller;

import com.formasiserver.domain.auth.security.AuthenticatedUser;
import com.formasiserver.domain.survey.dto.request.MySurveyResponseFilter;
import com.formasiserver.domain.survey.dto.request.ReportSubmitRequest;
import com.formasiserver.domain.survey.dto.request.SurveyCreateRequest;
import com.formasiserver.domain.survey.dto.request.SurveyExploreDuration;
import com.formasiserver.domain.survey.dto.request.SurveyExploreSort;
import com.formasiserver.domain.survey.dto.request.SurveyScreenshotUploadRequest;
import com.formasiserver.domain.survey.dto.request.SurveySubmitRequest;
import com.formasiserver.domain.survey.dto.request.SurveyTargetIncreaseRequest;
import com.formasiserver.domain.survey.dto.response.MyRegisteredSurveyResponse;
import com.formasiserver.domain.survey.dto.response.MySurveyResponse;
import com.formasiserver.domain.survey.dto.response.ReceivedSurveyResponsesResponse;
import com.formasiserver.domain.survey.dto.response.ReportDetailResponse;
import com.formasiserver.domain.survey.dto.response.ReportSubmitResponse;
import com.formasiserver.domain.survey.dto.response.RespondentReportDetailResponse;
import com.formasiserver.domain.survey.dto.response.SurveyCloseResponse;
import com.formasiserver.domain.survey.dto.response.SurveyCreateResponse;
import com.formasiserver.domain.survey.dto.response.SurveyDetailResponse;
import com.formasiserver.domain.survey.dto.response.SurveyExploreItemResponse;
import com.formasiserver.domain.survey.dto.response.SurveyScreenshotAccessResponse;
import com.formasiserver.domain.survey.dto.response.SurveyScreenshotUploadResponse;
import com.formasiserver.domain.survey.dto.response.SurveyStartResponse;
import com.formasiserver.domain.survey.dto.response.SurveySubmitResponse;
import com.formasiserver.domain.survey.dto.response.SurveyTargetIncreaseQuoteResponse;
import com.formasiserver.domain.survey.dto.response.SurveyTargetIncreaseResponse;
import com.formasiserver.domain.survey.dto.response.TodaySurveyRecommendationsResponse;
import com.formasiserver.domain.survey.service.SurveyService;
import com.formasiserver.domain.survey.service.TodaySurveyRecommendationsService;
import com.formasiserver.domain.user.entity.UserStatus;
import com.formasiserver.global.exception.ApiException;
import com.formasiserver.global.exception.ErrorCode;
import com.formasiserver.global.response.BaseResponse;
import com.formasiserver.global.response.CursorSliceResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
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
@RequestMapping("/api/v1/surveys")
public class SurveyController implements SurveyApi {

    private final SurveyService surveyService;
    private final TodaySurveyRecommendationsService recommendationsService;

    @Override
    @GetMapping("/recommendations/today")
    public ResponseEntity<BaseResponse<TodaySurveyRecommendationsResponse>> todayRecommendations(
            @AuthenticationPrincipal AuthenticatedUser principal) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(BaseResponse.success(recommendationsService.findToday(principal.userId())));
    }

    @Override
    @PutMapping("/{surveyId}/recommendation-hidden")
    public ResponseEntity<BaseResponse<TodaySurveyRecommendationsResponse>> hideRecommendation(
            @AuthenticationPrincipal AuthenticatedUser principal, @PathVariable("surveyId") long surveyId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(BaseResponse.success(recommendationsService.hideRecommendation(principal.userId(), surveyId)));
    }

    @Override
    @GetMapping
    public BaseResponse<CursorSliceResponse<SurveyExploreItemResponse>> explore(
            @AuthenticationPrincipal AuthenticatedUser principal,
            @RequestParam(name = "cursor", required = false) @Nullable String cursor,
            @RequestParam(name = "size", defaultValue = "20") int size,
            @RequestParam(name = "duration", defaultValue = "ALL") SurveyExploreDuration duration,
            @RequestParam(name = "sort", defaultValue = "NEWEST") SurveyExploreSort sort,
            @RequestParam(name = "excludeParticipated", defaultValue = "false") boolean excludeParticipated,
            @RequestParam(name = "excludeProfileMismatch", defaultValue = "false") boolean excludeProfileMismatch) {
        requireCompletedOnboarding(principal);
        return BaseResponse.success(surveyService.explore(principal.userId(), cursor, size, duration, sort,
                excludeParticipated, excludeProfileMismatch));
    }

    @Override
    @GetMapping("/me")
    public BaseResponse<CursorSliceResponse<MyRegisteredSurveyResponse>> myRegisteredSurveys(
            @AuthenticationPrincipal AuthenticatedUser principal,
            @RequestParam(name = "cursor", required = false) @Nullable String cursor,
            @RequestParam(name = "size", defaultValue = "20") int size) {
        requireCompletedOnboarding(principal);
        return BaseResponse.success(surveyService.findRegisteredSurveys(principal.userId(), cursor, size));
    }

    @Override
    @PostMapping("/{surveyId}/close")
    public BaseResponse<SurveyCloseResponse> close(@AuthenticationPrincipal AuthenticatedUser principal,
            @PathVariable("surveyId") long surveyId) {
        return BaseResponse.success(surveyService.closeEarly(principal.userId(), surveyId));
    }

    @Override
    @GetMapping("/{surveyId}/target-increases")
    public BaseResponse<SurveyTargetIncreaseQuoteResponse> quoteTargetIncrease(
            @AuthenticationPrincipal AuthenticatedUser principal, @PathVariable("surveyId") long surveyId,
            @RequestParam("additionalCount") int additionalCount) {
        return BaseResponse.success(surveyService.quoteTargetIncrease(principal.userId(), surveyId, additionalCount));
    }

    @Override
    @PostMapping("/{surveyId}/target-increases")
    public BaseResponse<SurveyTargetIncreaseResponse> increaseTarget(@AuthenticationPrincipal AuthenticatedUser principal,
            @PathVariable("surveyId") long surveyId, @Valid @RequestBody SurveyTargetIncreaseRequest request) {
        return BaseResponse.success(surveyService.increaseTarget(principal.userId(), surveyId, request));
    }

    @Override
    @GetMapping("/me/responses")
    public BaseResponse<CursorSliceResponse<MySurveyResponse>> mySurveyResponses(
            @AuthenticationPrincipal AuthenticatedUser principal,
            @RequestParam(name = "status", defaultValue = "ALL") MySurveyResponseFilter filter,
            @RequestParam(name = "cursor", required = false) @Nullable String cursor,
            @RequestParam(name = "size", defaultValue = "20") int size) {
        requireCompletedOnboarding(principal);
        return BaseResponse.success(surveyService.findSurveyResponses(principal.userId(), filter, cursor, size));
    }

    @Override
    @GetMapping("/{surveyId}/responses")
    public ResponseEntity<BaseResponse<ReceivedSurveyResponsesResponse>> receivedResponses(
            @AuthenticationPrincipal AuthenticatedUser principal, @PathVariable("surveyId") long surveyId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(BaseResponse.success(surveyService.findReceivedResponses(principal.userId(), surveyId)));
    }

    @Override
    @GetMapping("/{surveyId}/responses/{responseId}/screenshot")
    public ResponseEntity<BaseResponse<SurveyScreenshotAccessResponse>> receivedResponseScreenshot(
            @AuthenticationPrincipal AuthenticatedUser principal, @PathVariable("surveyId") long surveyId,
            @PathVariable("responseId") long responseId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(BaseResponse.success(
                surveyService.getReceivedResponseScreenshot(principal.userId(), surveyId, responseId)));
    }

    @Override
    @PostMapping("/{surveyId}/responses/{responseId}/report/uploads")
    public BaseResponse<SurveyScreenshotUploadResponse> createReportEvidenceUpload(
            @AuthenticationPrincipal AuthenticatedUser principal, @PathVariable("surveyId") long surveyId,
            @PathVariable("responseId") long responseId, @Valid @RequestBody SurveyScreenshotUploadRequest request) {
        return BaseResponse.success(surveyService.createReportEvidenceUpload(
                principal.userId(), surveyId, responseId, request.contentType()));
    }

    @Override
    @PostMapping("/{surveyId}/responses/{responseId}/report")
    @ResponseStatus(HttpStatus.CREATED)
    public BaseResponse<ReportSubmitResponse> submitReport(@AuthenticationPrincipal AuthenticatedUser principal,
            @PathVariable("surveyId") long surveyId, @PathVariable("responseId") long responseId,
            @Valid @RequestBody ReportSubmitRequest request) {
        return BaseResponse.success(surveyService.submitReport(principal.userId(), surveyId, responseId, request));
    }

    @Override
    @GetMapping("/{surveyId}/responses/{responseId}/report")
    public ResponseEntity<BaseResponse<ReportDetailResponse>> reportDetail(
            @AuthenticationPrincipal AuthenticatedUser principal, @PathVariable("surveyId") long surveyId,
            @PathVariable("responseId") long responseId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(BaseResponse.success(surveyService.getReportDetail(principal.userId(), surveyId, responseId)));
    }

    @Override
    @GetMapping("/reports/{reportId}/reclaim-detail")
    public ResponseEntity<BaseResponse<RespondentReportDetailResponse>> respondentReportDetail(
            @AuthenticationPrincipal AuthenticatedUser principal, @PathVariable("reportId") long reportId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(BaseResponse.success(surveyService.getRespondentReportDetail(principal.userId(), reportId)));
    }

    @Override
    @GetMapping("/{surveyId}")
    public BaseResponse<SurveyDetailResponse> detail(@AuthenticationPrincipal AuthenticatedUser principal,
            @PathVariable("surveyId") long surveyId) {
        return BaseResponse.success(surveyService.getDetail(principal.userId(), surveyId));
    }

    @Override
    @PostMapping("/{surveyId}/responses/start")
    public BaseResponse<SurveyStartResponse> start(@AuthenticationPrincipal AuthenticatedUser principal,
            @PathVariable("surveyId") long surveyId) {
        return BaseResponse.success(surveyService.start(principal.userId(), surveyId));
    }

    @Override
    @PostMapping("/{surveyId}/responses/{responseId}/uploads")
    public BaseResponse<SurveyScreenshotUploadResponse> createScreenshotUpload(
            @AuthenticationPrincipal AuthenticatedUser principal, @PathVariable("surveyId") long surveyId,
            @PathVariable("responseId") long responseId, @Valid @RequestBody SurveyScreenshotUploadRequest request) {
        return BaseResponse.success(surveyService.createScreenshotUpload(
                principal.userId(), surveyId, responseId, request.contentType()));
    }

    @Override
    @PostMapping("/{surveyId}/responses/{responseId}/submit")
    public BaseResponse<SurveySubmitResponse> submit(@AuthenticationPrincipal AuthenticatedUser principal,
            @PathVariable("surveyId") long surveyId, @PathVariable("responseId") long responseId,
            @Valid @RequestBody SurveySubmitRequest request) {
        return BaseResponse.success(surveyService.submit(principal.userId(), surveyId, responseId, request));
    }

    @Override
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public BaseResponse<SurveyCreateResponse> register(@AuthenticationPrincipal AuthenticatedUser principal,
            @Valid @RequestBody SurveyCreateRequest request) {
        return BaseResponse.success(surveyService.register(principal.userId(), request));
    }

    private static void requireCompletedOnboarding(AuthenticatedUser principal) {
        if (principal.status() == UserStatus.PENDING) {
            throw new ApiException(ErrorCode.PROFILE_REQUIRED);
        }
    }
}
