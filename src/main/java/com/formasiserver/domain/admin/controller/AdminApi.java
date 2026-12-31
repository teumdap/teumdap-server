package com.formasiserver.domain.admin.controller;

import static com.formasiserver.global.config.SwaggerConfig.BEARER_AUTH;

import com.formasiserver.domain.admin.dto.request.AdminReportCancelRequest;
import com.formasiserver.domain.admin.dto.request.AdminReportDecisionRequest;
import com.formasiserver.domain.admin.dto.request.AdminReportFilter;
import com.formasiserver.domain.admin.dto.request.AdminSeedResponseReclaimRequest;
import com.formasiserver.domain.admin.dto.request.AdminSeedSurveyCreateRequest;
import com.formasiserver.domain.admin.dto.request.AdminSurveyDurationMeasurementRequest;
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
import com.formasiserver.domain.admin.dto.response.AdminUserProgressListResponse;
import com.formasiserver.domain.auth.security.AuthenticatedUser;
import com.formasiserver.domain.survey.dto.response.SurveyCloseResponse;
import com.formasiserver.domain.survey.dto.response.SurveyScreenshotAccessResponse;
import com.formasiserver.global.response.BaseResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ResponseEntity;

@Tag(name = "Admin", description = "운영진 전용 API")
@SecurityRequirement(name = BEARER_AUTH)
public interface AdminApi {

    @Operation(summary = "어드민 도움 시간 요약 조회",
            description = "전체 계정과 설문 보관 계정의 도움 시간 합계, 시스템 계정 잔액, 합계가 0인지 반환합니다.")
    @ApiResponse(responseCode = "200", description = "도움 시간 요약 조회 성공", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "401", description = "유효한 Access 토큰이 필요합니다.")
    @ApiResponse(responseCode = "403", description = "어드민 접근 권한이 없습니다.")
    BaseResponse<AdminHelpTimeSummaryResponse> helpTimeSummary();

    @Operation(summary = "어드민 도움 시간 내역 조회", description = """
            시스템 계정이 참여한 이동과 신규 가입 혜택 지급을 최신순으로 조회합니다.
            신규 가입 혜택 지급의 보내는 곳은 화면 표시용 시스템 계정입니다.
            `all=true`이면 페이지 제한 없이 검색 조건에 해당하는 행을 반환합니다.
            """)
    @ApiResponse(responseCode = "200", description = "도움 시간 내역 조회 성공", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "페이징 값이 올바르지 않습니다.")
    @ApiResponse(responseCode = "401", description = "유효한 Access 토큰이 필요합니다.")
    @ApiResponse(responseCode = "403", description = "어드민 접근 권한이 없습니다.")
    BaseResponse<AdminHelpTimeTransactionListResponse> listHelpTimeTransactions(
            @Parameter(description = "보낸 곳이나 받은 곳의 닉네임 또는 보관 설문 제목에 포함된 검색어") String keyword,
            @Parameter(description = "0부터 시작하는 페이지 번호. 기본값은 0입니다.") int page,
            @Parameter(description = "페이지당 행 수. 1~100이며 기본값은 20입니다.") int size,
            @Parameter(description = "전체 조회 플래그. true이면 page와 size를 무시합니다.") boolean all);

    @Operation(summary = "시드 설문 등록", description = "폼앗이 명의로 등록하고 시스템 도움 시간을 예치합니다.")
    @ApiResponse(responseCode = "201", description = "시드 설문 등록 성공", useReturnTypeSchema = true)
    BaseResponse<AdminSeedSurveyCreateResponse> registerSeedSurvey(
            @Parameter(hidden = true) AuthenticatedUser principal, AdminSeedSurveyCreateRequest request);

    @Operation(summary = "어드민 시드 설문 목록 조회", description = """
            두 종류의 시드 설문을 최신 등록순으로 조회하고 확정·진행 중 인원을 함께 반환합니다.
            `all=true`이면 제목 검색을 적용한 전체 행을 반환합니다.
            """)
    @ApiResponse(responseCode = "200", description = "시드 설문 목록 조회 성공", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "페이징 값이 올바르지 않습니다.")
    @ApiResponse(responseCode = "401", description = "유효한 Access 토큰이 필요합니다.")
    @ApiResponse(responseCode = "403", description = "어드민 접근 권한이 없습니다.")
    BaseResponse<AdminSeedSurveyListResponse> listSeedSurveys(
            @Parameter(description = "설문 제목에 포함된 검색어") String keyword,
            @Parameter(description = "0부터 시작하는 페이지 번호. 기본값은 0입니다.") int page,
            @Parameter(description = "페이지당 행 수. 1~100이며 기본값은 20입니다.") int size,
            @Parameter(description = "전체 복사용 플래그. true이면 page와 size를 무시합니다.") boolean all);

    @Operation(summary = "어드민 설문 체감 소요 시간 목록 조회", description = """
            시드를 포함한 설문을 최신 등록순으로 조회합니다. 실측 평균과 체감 응답 분포는 확정 응답을 기준으로 집계합니다.
            활동 중인 운영진의 측정 칸과 저장된 모든 운영진 측정값의 평균을 함께 반환합니다.
            `all=true`이면 검색과 필터를 적용한 전체 행을 반환합니다.
            """)
    @ApiResponse(responseCode = "200", description = "체감 소요 시간 목록 조회 성공", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "필터 또는 페이징 값이 올바르지 않습니다.")
    @ApiResponse(responseCode = "401", description = "유효한 Access 토큰이 필요합니다.")
    @ApiResponse(responseCode = "403", description = "어드민 접근 권한이 없습니다.")
    BaseResponse<AdminSurveyDurationListResponse> listSurveyDurations(
            @Parameter(hidden = true) AuthenticatedUser principal,
            @Parameter(description = "등록자 표시 닉네임 또는 설문 제목에 포함된 검색어") String keyword,
            @Parameter(description = "반올림 전 길어요 비율이 30% 이상인 설문만 조회합니다.") boolean longOnly,
            @Parameter(description = "0부터 시작하는 페이지 번호. 기본값은 0입니다.") int page,
            @Parameter(description = "페이지당 행 수. 1~100이며 기본값은 20입니다.") int size,
            @Parameter(description = "전체 복사용 플래그. true이면 page와 size를 무시합니다.") boolean all);

    @Operation(summary = "어드민 설문 모집 성과 요약 조회", description = """
            출시일 한국 시간 자정부터 28일간 등록된 일반 설문의 공식 성공률과 3·5·7일 평균·중앙값 모집률을 반환합니다.
            출시일이 미설정이면 두 지표 모두 null입니다. 출시일이 설정되어 있어도 표본이 없으면 비율과 판정은 null입니다.
            """)
    @ApiResponse(responseCode = "200", description = "설문 모집 성과 요약 조회 성공", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "401", description = "유효한 Access 토큰이 필요합니다.")
    @ApiResponse(responseCode = "403", description = "어드민 접근 권한이 없습니다.")
    BaseResponse<AdminSurveyRecruitmentSummaryResponse> surveyRecruitmentSummary();

    @Operation(summary = "어드민 설문 모집 현황 목록 조회", description = """
            일반 설문을 최신 등록순으로 조회합니다. 등록 후 7일이 지난 설문의 목표 미달 여부를
            최초 목표 인원으로 판정합니다. `all=true`이면 검색과 필터를 적용한 전체 행을 반환합니다.
            """)
    @ApiResponse(responseCode = "200", description = "설문 모집 현황 목록 조회 성공", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "필터 또는 페이징 값이 올바르지 않습니다.")
    @ApiResponse(responseCode = "401", description = "유효한 Access 토큰이 필요합니다.")
    @ApiResponse(responseCode = "403", description = "어드민 접근 권한이 없습니다.")
    BaseResponse<AdminSurveyRecruitmentListResponse> listSurveyRecruitment(
            @Parameter(description = "등록자 표시 닉네임 또는 설문 제목에 포함된 검색어") String keyword,
            @Parameter(description = "7일 안에 최초 목표의 90%에 도달하지 못한 설문만 조회합니다.") boolean missedOnly,
            @Parameter(description = "0부터 시작하는 페이지 번호. 기본값은 0입니다.") int page,
            @Parameter(description = "페이지당 행 수. 1~100이며 기본값은 20입니다.") int size,
            @Parameter(description = "전체 복사용 플래그. true이면 page와 size를 무시합니다.") boolean all);

    @Operation(summary = "어드민 사용자별 진행 현황 조회", description = """
            사용자별 단계 일시와 활동량을 가입 최신순으로 조회합니다.
            `all=true`이면 검색과 필터를 적용한 전체 행을 반환합니다.
            """)
    @ApiResponse(responseCode = "200", description = "사용자별 진행 현황 조회 성공", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "필터 또는 페이징 값이 올바르지 않습니다.")
    @ApiResponse(responseCode = "401", description = "유효한 Access 토큰이 필요합니다.")
    @ApiResponse(responseCode = "403", description = "어드민 접근 권한이 없습니다.")
    BaseResponse<AdminUserProgressListResponse> listUserProgress(
            @Parameter(description = "닉네임에 포함된 검색어") String keyword,
            @Parameter(description = "아직 완료하지 않은 단계가 있는 사용자만 조회합니다.") boolean blockedOnly,
            @Parameter(description = "0부터 시작하는 페이지 번호. 기본값은 0입니다.") int page,
            @Parameter(description = "페이지당 행 수. 1~100이며 기본값은 20입니다.") int size,
            @Parameter(description = "전체 복사용 플래그. true이면 page와 size를 무시합니다.") boolean all);

    @Operation(summary = "내 운영진 설문 소요 시간 입력", description = "활동 중인 운영진이 본인의 측정 시간을 분 단위로 저장하거나 수정합니다.")
    @ApiResponse(responseCode = "204", description = "측정 시간 저장 성공")
    @ApiResponse(responseCode = "400", description = "측정 시간은 양의 정수여야 합니다.")
    @ApiResponse(responseCode = "401", description = "유효한 Access 토큰이 필요합니다.")
    @ApiResponse(responseCode = "403", description = "어드민 접근 권한이 없습니다.")
    @ApiResponse(responseCode = "404", description = "설문을 찾을 수 없습니다.")
    ResponseEntity<Void> saveSurveyDurationMeasurement(@Parameter(hidden = true) AuthenticatedUser principal,
            long surveyId, AdminSurveyDurationMeasurementRequest request);

    @Operation(summary = "시드 설문 조기 마감", description = "빈자리의 보관 시간을 시스템 계정으로 반환합니다.")
    @ApiResponse(responseCode = "200", description = "시드 설문 마감 성공", useReturnTypeSchema = true)
    BaseResponse<SurveyCloseResponse> closeSeedSurvey(@Parameter(hidden = true) AuthenticatedUser principal, long surveyId);

    @Operation(summary = "시드 설문 확정 응답 조회")
    BaseResponse<AdminSeedSurveyResponsesResponse> listSeedResponses(long surveyId);

    @Operation(summary = "시드 설문 응답 인증 이미지 조회")
    BaseResponse<SurveyScreenshotAccessResponse> seedResponseScreenshot(long surveyId, long responseId);

    @Operation(summary = "시드 설문 응답 도움 시간 회수",
            description = "제출 후 7일 이내에 지급 시간을 시스템 계정으로 돌려주고 처리자와 사유를 기록합니다.")
    BaseResponse<AdminReportDecisionResponse> reclaimSeedResponse(
            @Parameter(hidden = true) AuthenticatedUser principal, long surveyId, long responseId,
            AdminSeedResponseReclaimRequest request);

    @Operation(summary = "어드민 신고 목록 조회", description = """
            신고를 접수순으로 조회합니다. `all=true`이면 검색과 필터를 적용한 모든 행을 반환합니다.
            탭별 건수에는 검색어를 적용하며, 현재 탭과 페이지에 관계없이 반환합니다.
            """)
    @ApiResponse(responseCode = "200", description = "신고 목록 조회 성공", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "필터 또는 페이징 값이 올바르지 않습니다.")
    @ApiResponse(responseCode = "401", description = "유효한 Access 토큰이 필요합니다.")
    @ApiResponse(responseCode = "403", description = "어드민 접근 권한이 없습니다.")
    BaseResponse<AdminReportListResponse> listReports(
            @Parameter(description = "ALL 전체, PENDING_REVIEW 확인 대기, COMPLETED 회수·반려", example = "PENDING_REVIEW")
            AdminReportFilter status,
            @Parameter(description = "신고자·응답자 닉네임 또는 설문 제목에 포함된 검색어") String keyword,
            @Parameter(description = "0부터 시작하는 페이지 번호. 기본값은 0입니다.", example = "0") int page,
            @Parameter(description = "페이지당 행 수. 1~100이며 기본값은 20입니다.", example = "20") int size,
            @Parameter(description = "전체 복사용 플래그. true이면 page와 size를 무시합니다.", example = "false") boolean all);

    @Operation(summary = "어드민 신고 상세 조회", description = """
            신고 사유, 증거 이미지, 응답 인증 이미지와 처리 정보를 조회합니다.
            이미지 조회 URL은 발급 후 5분간 유효합니다.
            """)
    @ApiResponse(responseCode = "200", description = "신고 상세 조회 성공", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "401", description = "유효한 Access 토큰이 필요합니다.")
    @ApiResponse(responseCode = "403", description = "어드민 접근 권한이 없습니다.")
    @ApiResponse(responseCode = "404", description = "신고를 찾을 수 없습니다.")
    BaseResponse<AdminReportDetailResponse> reportDetail(
            @Parameter(description = "신고 ID", example = "17") long reportId);

    @Operation(summary = "어드민 신고 회수·반려", description = """
            확인 대기 신고를 한 번 처리합니다. 회수하면 지급된 도움 시간을 응답자에게서 차감해 등록자에게 반환합니다.
            반려하면 시간 이동 없이 처리 결과를 기록합니다.
            """)
    @ApiResponse(responseCode = "200", description = "신고 처리 성공", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "결정 또는 설명이 올바르지 않습니다.")
    @ApiResponse(responseCode = "401", description = "유효한 Access 토큰이 필요합니다.")
    @ApiResponse(responseCode = "403", description = "어드민 접근 권한이 없습니다.")
    @ApiResponse(responseCode = "404", description = "신고를 찾을 수 없습니다.")
    @ApiResponse(responseCode = "409", description = "이미 처리된 신고입니다.")
    BaseResponse<AdminReportDecisionResponse> decideReport(
            @Parameter(hidden = true) AuthenticatedUser principal,
            @Parameter(description = "신고 ID", example = "17") long reportId,
            AdminReportDecisionRequest request);

    @Operation(summary = "어드민 신고 취소", description = """
            회수 완료된 신고를 취소하고 응답자의 도움 시간을 일반 시간으로 복구합니다.
            운영 계정 또는 일반 설문의 등록자 계정에서 복구한 시간만큼 차감합니다.
            """)
    @ApiResponse(responseCode = "200", description = "신고 취소 및 시간 복구 성공", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "복구 재원이 올바르지 않습니다.")
    @ApiResponse(responseCode = "401", description = "유효한 Access 토큰이 필요합니다.")
    @ApiResponse(responseCode = "403", description = "어드민 접근 권한이 없습니다.")
    @ApiResponse(responseCode = "404", description = "신고를 찾을 수 없습니다.")
    @ApiResponse(responseCode = "409", description = "회수 완료 상태가 아닙니다.")
    BaseResponse<AdminReportDecisionResponse> cancelReport(
            @Parameter(hidden = true) AuthenticatedUser principal,
            @Parameter(description = "신고 ID", example = "17") long reportId,
            AdminReportCancelRequest request);
}
