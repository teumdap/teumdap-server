package com.formasiserver.domain.survey.controller;

import static com.formasiserver.global.config.SwaggerConfig.BEARER_AUTH;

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
import com.formasiserver.global.response.BaseResponse;
import com.formasiserver.global.response.CursorSliceResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.jspecify.annotations.Nullable;
import org.springframework.http.ResponseEntity;

@Tag(name = "Survey", description = "설문 등록, 조회, 참여 및 인증")
@SecurityRequirement(name = BEARER_AUTH)
public interface SurveyApi {

    @Operation(summary = "오늘의 추천 설문 조회", description = """
            한국 시간 기준으로 추천 설문을 최대 10개 선정하고 당일 추천 순서를 유지합니다.
            기본 목표는 앞 3개입니다. 지급 예정 시간이 15분 미만이면 순서대로 최대 5개까지 담습니다.
            오늘 확정된 목표 설문은 완료로 표시합니다. 오늘 전체 적립 시간에는 목표 밖 응답도 포함합니다.
            """)
    @ApiResponse(responseCode = "200", description = "오늘의 추천 및 목표 진행률 조회 성공", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "401", description = "유효한 Access 토큰이 필요합니다.")
    @ApiResponse(responseCode = "403", description = "PROFILE_REQUIRED, ACCOUNT_SUSPENDED 또는 ACCOUNT_WITHDRAWN")
    ResponseEntity<BaseResponse<TodaySurveyRecommendationsResponse>> todayRecommendations(
            @Parameter(hidden = true) AuthenticatedUser principal);

    @Operation(summary = "홈 추천 설문 숨김", description = """
            해당 설문을 내 홈 추천에서 영구히 숨기고 남은 후보를 추천 목록 뒤에 채웁니다.
            갱신된 추천과 목표 진행률을 반환합니다. 이미 숨긴 설문을 다시 요청해도 현재 홈 데이터를 반환합니다.
            """)
    @ApiResponse(responseCode = "200", description = "갱신된 오늘의 추천 및 목표 진행률", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "401", description = "유효한 Access 토큰이 필요합니다.")
    @ApiResponse(responseCode = "403", description = "PROFILE_REQUIRED, ACCOUNT_SUSPENDED 또는 ACCOUNT_WITHDRAWN")
    @ApiResponse(responseCode = "404", description = "설문을 찾을 수 없습니다.")
    ResponseEntity<BaseResponse<TodaySurveyRecommendationsResponse>> hideRecommendation(
            @Parameter(hidden = true) AuthenticatedUser principal, long surveyId);
    @Operation(summary = "전체 설문 목록 조회", description = """
            모집 중인 설문을 조회합니다. 기본 정렬은 최신 등록순이며, 진행 중인 슬롯으로 자리가 잠시 꽉 찬 설문도 포함합니다.
            다음 페이지는 같은 필터와 정렬에 `data.pageInfo.nextCursor`를 전달해 조회합니다.
            필터나 정렬을 바꾸면 커서를 생략하고 첫 페이지를 조회합니다.
            대상 제외 필터는 요청당 후보를 최대 500개 판정합니다. 상한 이후에 조회할 후보가 남으면
            `data.content`가 비어 있거나 `size`보다 적어도 `hasNext`는 true입니다.
            마지막 페이지의 `nextCursor`는 null이며, 결과가 없으면 `data.content`는 빈 배열입니다.
            """)
    @ApiResponse(responseCode = "200", description = "전체 설문 목록 조회 성공", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "필터, 정렬, 커서 또는 페이지 크기가 올바르지 않습니다.")
    @ApiResponse(responseCode = "401", description = "유효한 Access 토큰이 필요합니다.")
    @ApiResponse(responseCode = "403", description = "온보딩 전이거나 정지 또는 탈퇴한 계정")
    BaseResponse<CursorSliceResponse<SurveyExploreItemResponse>> explore(
            @Parameter(hidden = true) AuthenticatedUser principal,
            @Parameter(description = "직전 응답의 data.pageInfo.nextCursor. 첫 페이지에서는 생략합니다.") @Nullable String cursor,
            @Parameter(description = "페이지 크기. 1~50이며 기본값은 20입니다.", example = "20") int size,
            @Parameter(description = "설문 소요 시간 필터. 경계값을 포함하며 기본값은 ALL입니다.")
            SurveyExploreDuration duration,
            @Parameter(description = "설문 정렬. 기본값은 NEWEST입니다.") SurveyExploreSort sort,
            @Parameter(description = "true이면 내 응답이 확정된 설문을 제외합니다. 기본값은 false입니다.")
            boolean excludeParticipated,
            @Parameter(description = "true이면 내 프로필과 대상 조건이 맞지 않는 설문을 제외합니다. 기본값은 false입니다.")
            boolean excludeProfileMismatch);

    @Operation(summary = "신고 증거 이미지 업로드 URL 발급",
            description = "확정 응답 제출 후 7일 이내에 신고 증거 이미지 한 장을 업로드할 URL을 발급합니다.")
    @ApiResponse(responseCode = "200", description = "업로드 URL 발급 성공", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "404", description = "본인 설문의 확정 응답을 찾을 수 없습니다.")
    @ApiResponse(responseCode = "409", description = "이미 신고했거나 신고 기한이 지났습니다.")
    BaseResponse<SurveyScreenshotUploadResponse> createReportEvidenceUpload(
            @Parameter(hidden = true) AuthenticatedUser principal, long surveyId, long responseId,
            SurveyScreenshotUploadRequest request);

    @Operation(summary = "받은 응답 신고 접수",
            description = "사유와 업로드를 마친 증거 이미지 키를 제출하면 확인 대기 상태로 접수합니다.")
    @ApiResponse(responseCode = "201", description = "신고 접수 성공", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "신고 사유 또는 증거 이미지가 올바르지 않습니다.")
    @ApiResponse(responseCode = "404", description = "본인 설문의 확정 응답을 찾을 수 없습니다.")
    @ApiResponse(responseCode = "409", description = "이미 신고했거나 신고 기한이 지났습니다.")
    BaseResponse<ReportSubmitResponse> submitReport(@Parameter(hidden = true) AuthenticatedUser principal,
            long surveyId, long responseId, ReportSubmitRequest request);

    @Operation(summary = "받은 응답의 신고 내역 조회",
            description = """
                    설문 등록자가 자신이 접수한 신고의 사유, 처리 상태, 첨부한 증거 이미지를 조회합니다.
                    신고 기한이 지나도 내역을 열 수 있습니다. 증거 이미지 조회 URL은 발급 후 5분간 유효합니다.
                    """)
    @ApiResponse(responseCode = "200", description = "신고 내역 조회 성공", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "404", description = "본인 설문의 응답이나 신고 내역을 찾을 수 없습니다.")
    ResponseEntity<BaseResponse<ReportDetailResponse>> reportDetail(
            @Parameter(hidden = true) AuthenticatedUser principal, long surveyId, long responseId);

    @Operation(summary = "내 응답의 도움 시간 회수 내역 조회",
            description = "응답자가 자신의 응답에 대해 회수되었거나 회수 후 취소된 신고 내역을 조회합니다.")
    @ApiResponse(responseCode = "200", description = "회수 내역 조회 성공", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "401", description = "유효한 Access 토큰이 필요합니다.")
    @ApiResponse(responseCode = "403", description = "온보딩 전이거나 정지 또는 탈퇴한 계정")
    @ApiResponse(responseCode = "404", description = "본인 응답의 회수 내역을 찾을 수 없습니다.")
    ResponseEntity<BaseResponse<RespondentReportDetailResponse>> respondentReportDetail(
            @Parameter(hidden = true) AuthenticatedUser principal, long reportId);

    @Operation(summary = "내가 등록한 설문 목록 조회", description = """
            본인이 등록한 설문과 모집 현황을 등록일 최신순으로 반환합니다.
            다음 페이지는 `data.pageInfo.nextCursor`를 전달해 조회합니다.
            마지막 페이지의 `nextCursor`는 null이며, 결과가 없으면 `data.content`는 빈 배열입니다.
            """)
    @ApiResponse(responseCode = "200", description = "등록한 설문 목록 조회 성공", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "커서 또는 페이지 크기가 올바르지 않습니다.")
    @ApiResponse(responseCode = "401", description = "유효한 Access 토큰이 필요합니다.")
    @ApiResponse(responseCode = "403", description = "온보딩 전이거나 정지 또는 탈퇴한 계정")
    BaseResponse<CursorSliceResponse<MyRegisteredSurveyResponse>> myRegisteredSurveys(
            @Parameter(hidden = true) AuthenticatedUser principal,
            @Parameter(description = "직전 응답의 data.pageInfo.nextCursor. 첫 페이지에서는 생략합니다.") @Nullable String cursor,
            @Parameter(description = "페이지 크기. 1~50이며 기본값은 20입니다.", example = "20") int size);

    @Operation(summary = "내 설문 조기 마감", description = """
            모집을 종료하고 빈자리 몫의 시간은 즉시 반환합니다. 이미 시작한 유효 슬롯은 만료 전까지 제출할 수 있습니다.
            마감 후 제출 없이 만료된 슬롯의 시간은 자동 반환됩니다.
            """)
    @ApiResponse(responseCode = "200", description = "설문 조기 마감 성공", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "401", description = "유효한 Access 토큰이 필요합니다.")
    @ApiResponse(responseCode = "403", description = "PROFILE_REQUIRED, ACCOUNT_SUSPENDED 또는 ACCOUNT_WITHDRAWN")
    @ApiResponse(responseCode = "404", description = "본인이 등록한 설문을 찾을 수 없습니다.")
    @ApiResponse(responseCode = "409", description = "SURVEY_CLOSED. 이미 마감되었거나 목표 인원을 달성했습니다.")
    BaseResponse<SurveyCloseResponse> close(@Parameter(hidden = true) AuthenticatedUser principal,
            @Parameter(description = "본인이 등록한 설문 ID", example = "17") long surveyId);

    @Operation(summary = "목표 인원 추가에 필요한 도움 시간 조회", description = """
            추가할 인원을 보내면 변경 후 전체 목표와 필요·사용 가능·부족 도움 시간을 계산합니다.
            조기 마감한 설문은 만료된 슬롯의 반환과 남은 보관 시간을 반영합니다. 조회는 잔액을 변경하지 않습니다.
            """)
    @ApiResponse(responseCode = "200", description = "인원 추가 미리보기 성공", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "추가할 인원이 누락됐거나 허용 범위를 벗어났습니다.")
    @ApiResponse(responseCode = "401", description = "유효한 Access 토큰이 필요합니다.")
    @ApiResponse(responseCode = "403", description = "PROFILE_REQUIRED, ACCOUNT_SUSPENDED 또는 ACCOUNT_WITHDRAWN")
    @ApiResponse(responseCode = "404", description = "본인이 등록한 설문을 찾을 수 없습니다.")
    BaseResponse<SurveyTargetIncreaseQuoteResponse> quoteTargetIncrease(
            @Parameter(hidden = true) AuthenticatedUser principal,
            @Parameter(description = "본인이 등록한 설문 ID", example = "17") long surveyId,
            @Parameter(description = "추가할 인원. 1명 이상입니다.", example = "2") int additionalCount);

    @Operation(summary = "내 설문의 목표 인원 추가", description = """
            `additionalCount`를 기존 목표 인원에 더하고 필요한 도움 시간을 예치합니다.
            목표 달성 또는 조기 마감 설문은 다시 모집합니다.
            미리보기의 `currentStatus`, `currentTargetCount`, `requiredMinutes`를 각각
            `expectedStatus`, `expectedTargetCount`, `expectedRequiredMinutes`로 보냅니다.
            모집 상태, 기존 목표 인원 또는 필요 시간이 바뀌면 미리보기를 다시 조회해야 합니다.
            """)
    @ApiResponse(responseCode = "200", description = "인원 추가 성공", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "잘못된 요청 또는 INVALID_SURVEY_TARGET_COUNT")
    @ApiResponse(responseCode = "401", description = "유효한 Access 토큰이 필요합니다.")
    @ApiResponse(responseCode = "403", description = "PROFILE_REQUIRED, ACCOUNT_SUSPENDED 또는 ACCOUNT_WITHDRAWN")
    @ApiResponse(responseCode = "404", description = "본인이 등록한 설문을 찾을 수 없습니다.")
    @ApiResponse(responseCode = "409", description = "INSUFFICIENT_HELP_TIME 또는 SURVEY_RECRUITMENT_CHANGED")
    BaseResponse<SurveyTargetIncreaseResponse> increaseTarget(@Parameter(hidden = true) AuthenticatedUser principal,
            @Parameter(description = "본인이 등록한 설문 ID", example = "17") long surveyId,
            SurveyTargetIncreaseRequest request);

    @Operation(summary = "내가 응답한 설문 목록 조회", description = """
            설문당 본인의 응답 한 건을 반환합니다. 확정 응답, 유효한 슬롯, 최신 이력 순으로 우선합니다.
            제출한 응답은 제출 시각, 미제출 슬롯은 시작 시각을 기준으로 최신순으로 정렬합니다.
            모집 중에 빈자리가 있으면 만료된 미제출 슬롯도 `IN_PROGRESS`로 표시합니다.
            다음 페이지는 같은 상태 필터에 `data.pageInfo.nextCursor`를 전달해 조회합니다.
            상태 필터를 바꾸면 커서를 생략하고 첫 페이지를 조회합니다.
            요청당 후보 응답을 최대 500건 판정합니다. 상한 이후에 후보가 남으면
            `data.content`가 비어 있거나 `size`보다 적어도 `hasNext`는 true입니다.
            마지막 페이지의 `nextCursor`는 null이며, 결과가 없으면 `data.content`는 빈 배열입니다.
            """)
    @ApiResponse(responseCode = "200", description = "응답한 설문 목록 조회 성공", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "상태 필터, 커서 또는 페이지 크기가 올바르지 않습니다.")
    @ApiResponse(responseCode = "401", description = "유효한 Access 토큰이 필요합니다.")
    @ApiResponse(responseCode = "403", description = "온보딩 전이거나 정지 또는 탈퇴한 계정")
    BaseResponse<CursorSliceResponse<MySurveyResponse>> mySurveyResponses(
            @Parameter(hidden = true) AuthenticatedUser principal,
            @Parameter(description = """
                    URL의 `status`에 아래 코드값을 보냅니다.

                    - `ALL` 전체 (기본값)
                    - `IN_PROGRESS` 진행 중
                    - `ACCEPTED` 인정
                    - `NOT_ACCEPTED` 미인정
                    """, example = "ALL") MySurveyResponseFilter filter,
            @Parameter(description = "직전 응답의 data.pageInfo.nextCursor. 첫 페이지에서는 생략합니다.") @Nullable String cursor,
            @Parameter(description = "페이지 크기. 1~50이며 기본값은 20입니다.", example = "20") int size);

    @Operation(summary = "내 설문이 받은 응답 조회", description = """
            설문 등록자가 모집 현황과 확정 응답을 제출 최신순으로 조회합니다.
            이전 목록에서 확인한 최신 응답보다 나중에 제출된 응답은 `newResponse`가 true입니다.
            첫 조회에서는 모든 응답이 신규입니다. 목록에 포함된 최신 응답의 제출 시각을 확인 기준으로 저장합니다.
            `screenshotUrl`은 응답 카드의 인증 이미지 미리보기에 쓸 수 있고 최대 5분간 유효합니다.
            `reportId`가 있으면 신고 내역을 열 수 있고, `canReport`가 true이면 새 신고를 접수할 수 있습니다.
            """)
    @ApiResponse(responseCode = "200", description = "모집 현황과 받은 응답", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "401", description = "유효한 Access 토큰이 필요합니다.")
    @ApiResponse(responseCode = "403", description = "온보딩 전이거나 정지 또는 탈퇴한 계정")
    @ApiResponse(responseCode = "404", description = "본인이 등록한 설문을 찾을 수 없습니다.")
    @ApiResponse(responseCode = "503", description = "SCREENSHOT_STORAGE_UNAVAILABLE")
    ResponseEntity<BaseResponse<ReceivedSurveyResponsesResponse>> receivedResponses(
            @Parameter(hidden = true) AuthenticatedUser principal,
            @Parameter(description = "본인이 등록한 설문 ID", example = "17") long surveyId);

    @Operation(summary = "받은 응답의 인증 이미지 조회·저장 URL 발급", description = """
            설문 등록자에게 확정 응답의 인증 이미지를 표시하거나 다운로드할 GET URL을 발급합니다.
            URL은 최대 5분간 유효합니다. 제출 후 30일이 지나면 새 URL을 발급하지 않습니다.
            """)
    @ApiResponse(responseCode = "200", description = "인증 이미지 조회·저장 URL 발급 성공", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "401", description = "유효한 Access 토큰이 필요합니다.")
    @ApiResponse(responseCode = "403", description = "온보딩 전이거나 정지 또는 탈퇴한 계정")
    @ApiResponse(responseCode = "404", description = "확정 응답을 찾을 수 없거나 접근할 수 있는 이미지가 없습니다.")
    @ApiResponse(responseCode = "503", description = "SCREENSHOT_STORAGE_UNAVAILABLE")
    ResponseEntity<BaseResponse<SurveyScreenshotAccessResponse>> receivedResponseScreenshot(
            @Parameter(hidden = true) AuthenticatedUser principal,
            @Parameter(description = "본인이 등록한 설문 ID", example = "17") long surveyId,
            @Parameter(description = "받은 확정 응답 ID", example = "123") long responseId);

    @Operation(summary = "설문 상세 조회", description = """
            설문 정보와 모집 현황, 내 참여 상태를 조회합니다.
            시작·인증 버튼은 `startAction.enabled`와 `certificationAction.enabled`로 활성 여부를 판단합니다.
            인증 버튼의 사유가 `START_REQUIRED`이면 “설문을 먼저 시작해 주세요” 안내만 표시합니다.
            """)
    @ApiResponse(responseCode = "200", description = "설문 상세 조회 성공", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "401", description = "유효한 Access 토큰이 필요합니다.")
    @ApiResponse(responseCode = "403", description = "PROFILE_REQUIRED, ACCOUNT_SUSPENDED 또는 ACCOUNT_WITHDRAWN")
    @ApiResponse(responseCode = "404", description = "설문을 찾을 수 없습니다.")
    BaseResponse<SurveyDetailResponse> detail(@Parameter(hidden = true) AuthenticatedUser principal, long surveyId);

    @Operation(summary = "설문 시작하기", description = """
            응답 자리를 확보하고 외부 설문 링크를 반환합니다. 유효한 자리가 있으면 기존 슬롯을 그대로 사용합니다.
            오늘 적립한 시간과 유효한 진행 중 슬롯의 소요 시간 합계가 200분 이상이면 새로 시작할 수 없습니다.
            하루 기준은 한국 시간 자정입니다.
            """)
    @ApiResponse(responseCode = "200", description = "응답 ID와 외부 설문 링크", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "401", description = "유효한 Access 토큰이 필요합니다.")
    @ApiResponse(responseCode = "403", description = "PROFILE_REQUIRED, ACCOUNT_SUSPENDED, ACCOUNT_WITHDRAWN, "
            + "OWN_SURVEY 또는 PROFILE_MISMATCH")
    @ApiResponse(responseCode = "404", description = "설문을 찾을 수 없습니다.")
    @ApiResponse(responseCode = "409", description = "ALREADY_RESPONDED, SURVEY_CLOSED, NO_SLOT_AVAILABLE 또는 "
            + "DAILY_HELP_TIME_LIMIT_REACHED")
    BaseResponse<SurveyStartResponse> start(@Parameter(hidden = true) AuthenticatedUser principal, long surveyId);

    @Operation(summary = "인증샷 업로드 URL 발급", description = """
            내 응답에 올릴 인증샷의 S3 URL을 발급합니다. URL은 5분간 유효합니다.
            JPG 또는 PNG 한 장을 최대 10MB(10,485,760바이트)까지 올릴 수 있습니다.
            `uploadUrl`로 PUT 요청을 보낼 때 `headers`를 그대로 넣고 본문에는 파일을 담습니다.
            업로드가 끝나면 `objectKey`로 인증을 제출합니다.
            """)
    @ApiResponse(responseCode = "200", description = "업로드 URL 발급 성공", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "지원하지 않는 이미지 형식 또는 파일 크기입니다.")
    @ApiResponse(responseCode = "401", description = "유효한 Access 토큰이 필요합니다.")
    @ApiResponse(responseCode = "403", description = "PROFILE_REQUIRED, ACCOUNT_SUSPENDED 또는 ACCOUNT_WITHDRAWN")
    @ApiResponse(responseCode = "404", description = "설문에 속한 본인 응답 슬롯을 찾을 수 없습니다.")
    @ApiResponse(responseCode = "409", description = "ALREADY_RESPONDED 또는 RESPONSE_NOT_CERTIFIABLE")
    @ApiResponse(responseCode = "503", description = "SCREENSHOT_STORAGE_UNAVAILABLE")
    BaseResponse<SurveyScreenshotUploadResponse> createScreenshotUpload(@Parameter(hidden = true) AuthenticatedUser principal,
            long surveyId, long responseId, SurveyScreenshotUploadRequest request);

    @Operation(summary = "응답 인증 제출", description = """
            인증샷 키와 체감 소요 시간을 제출합니다. 응답이 확정되면 도움 시간이 바로 적립됩니다.
            모집 중에 슬롯이 만료됐다면 빈자리가 있어야 인정됩니다.
            조기 마감 후에는 마감 전에 확보했고 제출 시점에도 유효한 슬롯만 인정됩니다.
            확정, 불인정, 같은 응답의 재제출 모두 조회 시점의 계정 전체 확정 응답 수(`confirmedResponseCount`)를 반환합니다.
            같은 응답을 다시 제출하면 기존 인증 결과와 현재 잔액을 반환합니다.
            첫 응답 축하 모달은 `status === 'CONFIRMED' && confirmedResponseCount === 1`일 때 표시하고,
            같은 응답의 재제출로 인한 중복 표시는 `responseId`로 방지합니다.
            """)
    @ApiResponse(responseCode = "200", description = "인증 확정(CONFIRMED) 또는 불인정(REJECTED)", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "입력값 또는 업로드한 인증 이미지가 올바르지 않습니다.")
    @ApiResponse(responseCode = "401", description = "유효한 Access 토큰이 필요합니다.")
    @ApiResponse(responseCode = "403", description = "PROFILE_REQUIRED, ACCOUNT_SUSPENDED 또는 ACCOUNT_WITHDRAWN")
    @ApiResponse(responseCode = "404", description = "설문에 속한 본인 응답 슬롯을 찾을 수 없습니다.")
    @ApiResponse(responseCode = "409", description = "다른 슬롯에서 이미 인증 확정(ALREADY_RESPONDED)")
    @ApiResponse(responseCode = "503", description = "SCREENSHOT_STORAGE_UNAVAILABLE")
    BaseResponse<SurveySubmitResponse> submit(@Parameter(hidden = true) AuthenticatedUser principal,
            long surveyId, long responseId, SurveySubmitRequest request);

    @Operation(summary = "설문 공개 등록", description = """
            등록하면 설문이 바로 공개됩니다. 소요 시간과 목표 인원을 곱한 만큼 도움 시간을 차감하며,
            가입 혜택 시간부터 사용합니다.
            목적이나 방식에서 `OTHER`를 선택하면 해당 내용을 직접 입력해야 합니다.
            """)
    @ApiResponse(responseCode = "201", description = "설문 등록 성공", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "설문 입력값이 올바르지 않습니다.")
    @ApiResponse(responseCode = "401", description = "유효한 Access 토큰이 필요합니다.")
    @ApiResponse(responseCode = "403", description = "PROFILE_REQUIRED, ACCOUNT_SUSPENDED 또는 ACCOUNT_WITHDRAWN")
    @ApiResponse(responseCode = "409", description = "INSUFFICIENT_HELP_TIME. 사용 가능한 도움 시간이 모자라면 부족한 분 수를, "
            + "잔액이 마이너스면 설문을 올릴 수 없다는 안내를 반환합니다.")
    BaseResponse<SurveyCreateResponse> register(@Parameter(hidden = true) AuthenticatedUser principal,
            SurveyCreateRequest request);
}
