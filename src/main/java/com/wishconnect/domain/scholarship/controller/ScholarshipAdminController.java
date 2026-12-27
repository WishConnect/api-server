package com.wishconnect.domain.scholarship.controller;

import com.wishconnect.domain.scholarship.collector.DedicatedNoticeCollectors;
import com.wishconnect.domain.scholarship.collector.UnivNoticeCollector;
import com.wishconnect.domain.scholarship.dto.AdminImageRowResponse;
import com.wishconnect.domain.scholarship.dto.AdminImageUrlRequest;
import com.wishconnect.domain.scholarship.dto.AdminIntakeRowResponse;
import com.wishconnect.domain.scholarship.dto.AdminOverviewResponse;
import com.wishconnect.domain.scholarship.dto.AdminRawDetailResponse;
import com.wishconnect.domain.scholarship.dto.AdminRawFailureResponse;
import com.wishconnect.domain.scholarship.dto.AdminScholarshipAnomalyResponse;
import com.wishconnect.domain.scholarship.dto.AdminScholarshipDetailResponse;
import com.wishconnect.domain.scholarship.dto.AdminImageSnapshot;
import com.wishconnect.domain.scholarship.dto.AdminScholarshipEditSnapshot;
import com.wishconnect.domain.scholarship.dto.AdminScholarshipRow;
import com.wishconnect.domain.scholarship.dto.AlwaysOpenScholarshipResponse;
import com.wishconnect.domain.scholarship.dto.CollectResultResponse;
import com.wishconnect.domain.scholarship.dto.MergeCandidateResponse;
import com.wishconnect.domain.scholarship.dto.MergeDetectionResponse;
import com.wishconnect.domain.scholarship.dto.ManualExcelImportResult;
import com.wishconnect.domain.scholarship.dto.ManualMergeCandidateRequest;
import com.wishconnect.domain.scholarship.dto.MergeCandidateNoteRequest;
import com.wishconnect.domain.scholarship.dto.MergeBulkApproveRequest;
import com.wishconnect.domain.scholarship.dto.MergeBulkRejectRequest;
import com.wishconnect.domain.scholarship.dto.MergeBulkResultResponse;
import com.wishconnect.domain.scholarship.dto.MergeResultResponse;
import com.wishconnect.domain.scholarship.dto.RawDismissRequest;
import com.wishconnect.domain.scholarship.dto.RawDismissResultResponse;
import com.wishconnect.domain.scholarship.dto.RawRestoreRequest;
import com.wishconnect.domain.scholarship.dto.RawRestoreResultResponse;
import com.wishconnect.domain.scholarship.entity.MergeCandidateStatus;
import com.wishconnect.domain.scholarship.entity.MergeCandidateOrigin;
import com.wishconnect.domain.scholarship.entity.ParseStatus;
import com.wishconnect.domain.scholarship.entity.RecruitmentStatus;
import com.wishconnect.domain.scholarship.service.RawScholarshipDismissService;
import com.wishconnect.domain.scholarship.service.MergeAuditDetail;
import com.wishconnect.domain.scholarship.service.ScholarshipDedupService;
import com.wishconnect.domain.scholarship.service.ScholarshipMergeBulkService;
import com.wishconnect.domain.scholarship.dto.NoticeParsingResponse;
import com.wishconnect.domain.scholarship.dto.ConditionExtractionResponse;
import com.wishconnect.domain.scholarship.dto.ConditionRefBackfillResponse;
import com.wishconnect.domain.scholarship.dto.RegionConditionBackfillResponse;
import com.wishconnect.domain.scholarship.dto.EnrichmentResult;
import com.wishconnect.domain.scholarship.dto.ExcelImportResult;
import com.wishconnect.domain.scholarship.dto.ReportResolveRequest;
import com.wishconnect.domain.scholarship.dto.ScholarshipManualRequest;
import com.wishconnect.domain.scholarship.dto.ScholarshipAdminChangeResult;
import com.wishconnect.domain.scholarship.dto.ScholarshipManualFullRequest;
import com.wishconnect.domain.scholarship.dto.ScholarshipManualFullResponse;
import com.wishconnect.domain.scholarship.dto.ScholarshipManualResponse;
import com.wishconnect.domain.scholarship.dto.ScholarshipReportResponse;
import com.wishconnect.domain.scholarship.entity.ReportStatus;
import com.wishconnect.domain.scholarship.entity.ReportReason;
import com.wishconnect.domain.scholarship.dto.ScholarshipSyncResponse;
import com.wishconnect.domain.scholarship.service.ConditionExtractionService;
import com.wishconnect.domain.scholarship.service.AdminScholarshipImageService;
import com.wishconnect.domain.scholarship.service.ConditionRefBackfillService;
import com.wishconnect.domain.scholarship.service.RegionConditionBackfillService;
import com.wishconnect.domain.scholarship.service.UnivNoticeLlmParsingService;
import com.wishconnect.domain.scholarship.service.ScholarshipAdminOverviewService;
import com.wishconnect.domain.scholarship.service.ScholarshipChangeSummarizer;
import com.wishconnect.domain.scholarship.service.ScholarshipTakedownService;
import com.wishconnect.domain.scholarship.dto.ScholarshipDeleteCheckResponse;
import com.wishconnect.domain.scholarship.dto.ScholarshipDeleteRequest;
import com.wishconnect.domain.scholarship.service.ScholarshipEnrichmentService;
import com.wishconnect.domain.scholarship.service.ScholarshipExcelService;
import com.wishconnect.domain.scholarship.service.ScholarshipManualService;
import com.wishconnect.domain.scholarship.service.ScholarshipManualAggregateService;
import com.wishconnect.domain.scholarship.service.ScholarshipManualExcelService;
import com.wishconnect.domain.scholarship.service.ScholarshipReportService;
import com.wishconnect.domain.scholarship.service.ScholarshipReviewHoldService;
import com.wishconnect.domain.scholarship.service.ScholarshipSyncService;
import com.wishconnect.global.audit.AdminAction;
import com.wishconnect.global.audit.AdminAuditLogService;
import com.wishconnect.global.common.ApiResponse;
import com.wishconnect.global.exception.CustomException;
import com.wishconnect.global.exception.ErrorCode;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * 장학금 데이터 파이프라인의 수동 트리거(운영/관리용)를 모은 컨트롤러.
 *
 * <p>모두 <b>ADMIN 전용</b>이다. 외부 API 호출·크롤링·LLM 호출을 유발해
 * 공공데이터 쿼터 소진, 대상 사이트 부하, LLM 과금으로 이어질 수 있어
 * 로그인만으로는 호출할 수 없어야 한다.
 */
@Slf4j
@Tag(name = "장학금 - 관리", description = "수집·동기화·조건추출 수동 트리거 (ADMIN 전용)")
@RestController
@RequestMapping("/api/v1/scholarships")
@RequiredArgsConstructor
@PreAuthorize("hasRole('ADMIN')")
@Profile("!test")
public class ScholarshipAdminController {

	private final ScholarshipSyncService scholarshipSyncService;
	private final UnivNoticeCollector univNoticeCollector;
	private final DedicatedNoticeCollectors dedicatedNoticeCollectors;
	private final ConditionExtractionService conditionExtractionService;
	private final ConditionRefBackfillService conditionRefBackfillService;
	private final RegionConditionBackfillService regionConditionBackfillService;
	private final UnivNoticeLlmParsingService univNoticeLlmParsingService;
	private final ScholarshipDedupService scholarshipDedupService;
	private final ScholarshipMergeBulkService scholarshipMergeBulkService;
	private final ScholarshipManualService scholarshipManualService;
	private final ScholarshipManualAggregateService scholarshipManualAggregateService;
	private final ScholarshipManualExcelService scholarshipManualExcelService;
	private final ScholarshipReportService scholarshipReportService;
	private final ScholarshipAdminOverviewService scholarshipAdminOverviewService;
	private final ScholarshipExcelService scholarshipExcelService;
	private final ScholarshipEnrichmentService scholarshipEnrichmentService;
	private final AdminScholarshipImageService adminScholarshipImageService;
	private final AdminAuditLogService adminAuditLogService;
	private final ScholarshipChangeSummarizer scholarshipChangeSummarizer;
	private final ScholarshipTakedownService scholarshipTakedownService;
	private final RawScholarshipDismissService rawScholarshipDismissService;
	private final ScholarshipReviewHoldService scholarshipReviewHoldService;

	@Operation(summary = "데이터 현황 요약",
			description = "원본 파싱 상태와 출처별 파싱 품질을 집계한다. 수집기를 고쳤을 때 "
					+ "채움률이 오르는지로 효과를 확인한다. (ADMIN 전용)")
	@GetMapping("/admin/overview")
	public ApiResponse<AdminOverviewResponse> adminOverview() {
		return ApiResponse.ok(scholarshipAdminOverviewService.overview());
	}

	@GetMapping("/admin/always-open")
	@Operation(summary = "상시모집 장학금 관리 목록", description = "마감일이 없어 자동 마감할 수 없는 ALWAYS_OPEN 공고를 오래된 순으로 조회합니다. 원문 링크를 확인한 뒤 PATCH /manual/{scholarshipId}로 CLOSED 처리할 수 있습니다.")
	public ApiResponse<Page<AlwaysOpenScholarshipResponse>> alwaysOpen(Pageable pageable) {
		return ApiResponse.ok(scholarshipAdminOverviewService.alwaysOpen(pageable));
	}

	@PatchMapping("/admin/always-open/{scholarshipId}/confirm")
	@Operation(summary = "상시모집 계속 진행 확인",
			description = "관리자가 원문에서 모집이 계속됨을 확인한 시각을 기록합니다. "
					+ "마감 처리는 장학금 직접 수정 API로 CLOSED를 전달합니다.")
	public ApiResponse<Void> confirmAlwaysOpen(
			@AuthenticationPrincipal String actorId,
			@PathVariable Long scholarshipId) {
		scholarshipAdminOverviewService.confirmAlwaysOpen(scholarshipId);
		adminAuditLogService.record(UUID.fromString(actorId), AdminAction.SCHOLARSHIP_UPDATE,
				"SCHOLARSHIP", scholarshipId, "상시모집 계속 진행 확인");
		return ApiResponse.ok();
	}

	@Operation(summary = "최근 수집 장학금 목록",
			description = "최근에 들어온 순서로 파싱 결과를 훑어본다. source 로 출처를 좁힐 수 있다. (ADMIN 전용)")
	@GetMapping("/admin/recent")
	public ApiResponse<List<AdminScholarshipRow>> adminRecent(
			@RequestParam(required = false) String source,
			@RequestParam(required = false) Integer size) {
		return ApiResponse.ok(scholarshipAdminOverviewService.recent(source, size));
	}

	@Operation(summary = "전일 신규 수집 원본 목록",
			description = "기본은 한국 시간 기준 전날 수집된 raw_scholarship입니다. 날짜·출처·파싱상태·검색어로 좁힐 수 있습니다.")
	@GetMapping("/admin/intake")
	public ApiResponse<Page<AdminIntakeRowResponse>> adminIntake(
			@RequestParam(required = false) LocalDate date,
			@RequestParam(required = false) String keyword,
			@RequestParam(required = false) String source,
			@RequestParam(required = false) ParseStatus status,
			Pageable pageable) {
		return ApiResponse.ok(scholarshipAdminOverviewService.intake(date, keyword, source, status, pageable));
	}

	@Operation(summary = "관리자 원본 통합 상세",
			description = "파싱되지 않은 원본도 조회하며, 연결된 장학금이 있으면 조건·서류·이미지 상세를 함께 반환합니다.")
	@GetMapping("/admin/raw/{rawId}")
	public ApiResponse<AdminRawDetailResponse> adminRawDetail(@PathVariable Long rawId) {
		return ApiResponse.ok(scholarshipAdminOverviewService.rawDetail(rawId));
	}

	@Operation(summary = "관리자 장학금 전체 검색",
			description = "제목·기관 검색과 출처·모집 상태·삭제 포함 여부로 파싱 결과를 조회합니다. "
					+ "각 행은 누락 필드 여부를 함께 반환하며 ADMIN만 호출할 수 있습니다.")
	@GetMapping("/admin/scholarships")
	public ApiResponse<Page<AdminScholarshipRow>> adminScholarships(
			@RequestParam(required = false) String keyword,
			@RequestParam(required = false) String source,
			@RequestParam(required = false) RecruitmentStatus status,
			@RequestParam(defaultValue = "false") boolean includeDeleted,
			@RequestParam(required = false) Boolean reviewHeld,
			Pageable pageable) {
		return ApiResponse.ok(scholarshipAdminOverviewService.search(
				keyword, source, status, includeDeleted, reviewHeld, pageable));
	}

	@Operation(summary = "검수 대기 장학금 공개",
			description = """
					새로 수집돼 검수 대기(보류) 중인 장학금을 사용자에게 공개한다.
					보류 건은 일일 배치 끝에 문제가 없으면 자동으로 공개되고, 중복 후보는 병합·반려 때 풀린다.
					이 API 는 남은 사유(중복 검사 전·데이터 이상)가 있어도 사람이 확인한 것으로 보고 푼다.
					단, 대상 학교가 미확인이면 409(TARGET_SCHOOL_REQUIRED_TO_PUBLISH)로 막는다.
					이미 공개된 장학금에 호출해도 아무것도 바뀌지 않는다. (ADMIN 전용)
					""")
	@PostMapping("/admin/scholarships/{scholarshipId}/publish")
	public ApiResponse<Void> publishHeldScholarship(
			@AuthenticationPrincipal String actorId,
			@PathVariable Long scholarshipId) {
		ScholarshipReviewHoldService.PublishResult result = scholarshipReviewHoldService.publish(scholarshipId);
		if (result.wasHeld()) {
			adminAuditLogService.record(UUID.fromString(actorId), AdminAction.SCHOLARSHIP_PUBLISH,
					"SCHOLARSHIP", scholarshipId,
					"검수 대기 공개: " + result.title()
							+ (result.reasons().isEmpty() ? "" : " · 남아 있던 사유 " + String.join(", ", result.reasons())));
		}
		return ApiResponse.ok();
	}

	@Operation(summary = "관리자 장학금 통합 상세",
			description = "장학금 본문과 연결된 raw_scholarship, 조건·조건 참조, 제출서류, "
					+ "이미지 및 미리보기 URL을 한 번에 반환합니다. ADMIN 전용입니다.")
	@GetMapping("/admin/scholarships/{scholarshipId}")
	public ApiResponse<AdminScholarshipDetailResponse> adminScholarshipDetail(
			@PathVariable Long scholarshipId) {
		return ApiResponse.ok(scholarshipAdminOverviewService.detail(scholarshipId));
	}

	@Operation(summary = "파싱 실패·건너뜀 원본 목록",
			description = "FAILED, SKIPPED, IMAGE_ONLY 원본을 최근 실패 순으로 조회합니다. "
					+ "선택한 rawId는 대학 공지 LLM 파싱 API의 rawIds로 재처리할 수 있습니다. "
					+ "dismissed=false(기본)면 만료 처리된 원본을 빼고(사이드바 배지·대시보드 수치와 같음), "
					+ "dismissed=true 면 만료 처리된 원본만 상태와 무관하게 보여 줍니다.")
	@GetMapping("/admin/failures")
	public ApiResponse<Page<AdminRawFailureResponse>> adminFailures(
			@RequestParam(required = false) String keyword,
			@RequestParam(required = false) String source,
			@RequestParam(required = false) ParseStatus status,
			@RequestParam(defaultValue = "false") boolean retryableOnly,
			@RequestParam(defaultValue = "false") boolean dismissed,
			Pageable pageable) {
		return ApiResponse.ok(scholarshipAdminOverviewService.failures(
				keyword, source, status, retryableOnly, dismissed, pageable));
	}

	@Operation(summary = "실패 원본 만료 처리",
			description = """
					더 처리할 필요가 없는 실패·건너뜀·이미지만 있는 원본(1~100건)을 실패 재처리 목록에서 숨긴다.
					원본은 지우지 않고 dismissed_* 만 채우며, 매일 배치 파싱·LLM 재처리·공공데이터 동기화가 다시 처리하지 않는다.

					- reason 필수(PERIOD_EXPIRED·NOT_SCHOLARSHIP·DUPLICATE·OTHER), OTHER 면 note 필수(200자 이하)
					- closeLinkedScholarship=true 면 연결 장학금을 마감(CLOSED)으로 바꾼다(삭제 아님). 이미 마감·내려진 장학금은 건너뛴다.
					  마감한 장학금은 SCHOLARSHIP_UPDATE 감사 기록(전후 스냅샷)으로도 남아 복구할 수 있다
					- 연결 장학금이 OPEN/UPCOMING 이고 모집 마감 전이면 warningOpenScholarship=true(막지는 않는다)
					- 건마다 따로 처리해 결과(DISMISSED·SKIPPED·FAILED)를 돌려준다. 요청 1회당 RAW_SCHOLARSHIP_DISMISS 감사 기록 1건
					(ADMIN 전용)
					""")
	@PostMapping("/admin/failures/dismiss")
	public ApiResponse<RawDismissResultResponse> dismissFailures(
			@AuthenticationPrincipal String actorId,
			@RequestBody RawDismissRequest request) {
		return ApiResponse.ok(rawScholarshipDismissService.dismiss(request.rawIds(), request.reason(), request.note(),
				Boolean.TRUE.equals(request.closeLinkedScholarship()), UUID.fromString(actorId)));
	}

	@Operation(summary = "실패 원본 만료 처리 되돌리기",
			description = """
					만료 처리한 원본(1~100건)의 dismissed_* 를 비워 실패 재처리 목록에 다시 올린다. 연결 장학금의 모집 상태는
					되돌리지 않는다(응답 notice). 요청 1회당 RAW_SCHOLARSHIP_RESTORE 감사 기록 1건. (ADMIN 전용)
					""")
	@PostMapping("/admin/failures/restore")
	public ApiResponse<RawRestoreResultResponse> restoreFailures(
			@AuthenticationPrincipal String actorId,
			@RequestBody RawRestoreRequest request) {
		return ApiResponse.ok(rawScholarshipDismissService.restore(request.rawIds(), UUID.fromString(actorId)));
	}

	@Operation(summary = "장학금 데이터 이상 탐지",
			description = "날짜 역전, 종료일이 지난 OPEN, 기관·링크·조건 누락을 DB 규칙으로 탐지합니다.")
	@GetMapping("/admin/anomalies")
	public ApiResponse<Page<AdminScholarshipAnomalyResponse>> adminAnomalies(
			@RequestParam(required = false) String keyword,
			@RequestParam(required = false) String source,
			@RequestParam(required = false) RecruitmentStatus status,
			@RequestParam(required = false) String anomalyType,
			Pageable pageable) {
		return ApiResponse.ok(scholarshipAdminOverviewService.anomalies(
				keyword, source, status, anomalyType, pageable));
	}

	@Operation(summary = "관리자 이미지 목록",
			description = "장학금 연결 정보를 포함하며 이미지 없는 장학금도 필터로 조회합니다.")
	@GetMapping("/admin/images")
	public ApiResponse<Page<AdminImageRowResponse>> adminImages(
			@RequestParam(required = false) String keyword,
			@RequestParam(required = false) String source,
			@RequestParam(required = false) Boolean hasImage,
			Pageable pageable) {
		return ApiResponse.ok(scholarshipAdminOverviewService.images(keyword, source, hasImage, pageable));
	}

	@Operation(summary = "장학금 이미지 URL 등록·교체",
			description = "기존 이미지 행이 있으면 새 S3 객체로 교체합니다. 이전 S3 객체는 자동 삭제하지 않습니다.")
	@PutMapping("/admin/scholarships/{scholarshipId}/image-url")
	public ApiResponse<String> replaceImageUrl(@AuthenticationPrincipal String actorId,
			@PathVariable Long scholarshipId, @Valid @RequestBody AdminImageUrlRequest request) {
		AdminImageSnapshot.Replaced replaced =
				adminScholarshipImageService.replaceFromUrlWithSnapshot(scholarshipId, request.imageUrl());
		// 이전 S3 객체는 지우지 않으므로, 전후 스냅샷(S3 키·원본 주소)으로 이전 이미지를 찾아 되돌릴 수 있다.
		adminAuditLogService.recordChange(UUID.fromString(actorId), AdminAction.SCHOLARSHIP_IMAGE_UPDATE,
				"SCHOLARSHIP", scholarshipId, replaced.before() == null ? "이미지 URL 등록" : "이미지 URL 교체",
				replaced.before(), replaced.after());
		return ApiResponse.ok(replaced.url());
	}

	@Operation(summary = "장학금 이미지 파일 등록·교체")
	@PutMapping(value = "/admin/scholarships/{scholarshipId}/image-file",
			consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
	public ApiResponse<String> replaceImageFile(@AuthenticationPrincipal String actorId,
			@PathVariable Long scholarshipId, @RequestPart("file") MultipartFile file) {
		AdminImageSnapshot.Replaced replaced = adminScholarshipImageService.replaceFromUploadWithSnapshot(scholarshipId, file);
		adminAuditLogService.recordChange(UUID.fromString(actorId), AdminAction.SCHOLARSHIP_IMAGE_UPDATE,
				"SCHOLARSHIP", scholarshipId, replaced.before() == null ? "이미지 파일 등록" : "이미지 파일 교체",
				replaced.before(), replaced.after());
		return ApiResponse.ok(replaced.url());
	}

	@Operation(summary = "장학금 엑셀 내보내기",
			description = "팀원들이 나눠 수정할 수 있게 xlsx 로 내려받는다. ID 는 채워져 나가므로 "
					+ "수정 후 그대로 업로드하면 된다. (ADMIN 전용)")
	@GetMapping("/admin/excel")
	public ResponseEntity<byte[]> exportExcel() {
		byte[] body = scholarshipExcelService.export();
		String filename = "scholarships-" + LocalDate.now() + ".xlsx";
		return ResponseEntity.ok()
				.header(HttpHeaders.CONTENT_DISPOSITION,
						ContentDisposition.attachment().filename(filename, StandardCharsets.UTF_8).toString())
				.contentType(MediaType.parseMediaType(
						"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
				.body(body);
	}

	@Operation(summary = "장학금 엑셀 일괄 반영",
			description = "내보내기 받은 파일을 수정해 올린다. 빈 칸은 변경하지 않는다. "
					+ "기본은 검증만 하는 dryRun 이며, dryRun=false 로 보내야 실제로 반영된다. (ADMIN 전용)")
	@PostMapping("/admin/excel")
	public ApiResponse<ExcelImportResult> importExcel(
			@AuthenticationPrincipal String actorId,
			@RequestPart("file") MultipartFile file,
			@RequestParam(defaultValue = "true") boolean dryRun) {
		UUID actor = UUID.fromString(actorId);
		String fileName = file.getOriginalFilename();
		// 행마다 장학금 수정 기록(전후 스냅샷)을 남긴다. 기존 복구 기능으로 한 행씩 되돌릴 수 있다.
		ExcelImportResult result = scholarshipExcelService.importFrom(file, dryRun, (row, id, change) ->
				adminAuditLogService.recordChange(actor, AdminAction.SCHOLARSHIP_UPDATE, "SCHOLARSHIP", id,
						"엑셀 일괄 수정 %d행(파일=%s) · %s".formatted(row, fileName,
								scholarshipChangeSummarizer.summarize(change.before(), change.after())),
						change.before(), change.after()));
		// dryRun 은 DB 를 건드리지 않으므로 남기지 않는다. 실제 반영만 기록한다.
		if (!dryRun) {
			adminAuditLogService.record(UUID.fromString(actorId), AdminAction.EXCEL_IMPORT, null, null,
					"반영 %d행, 오류 %d행, 파일=%s"
							.formatted(result.appliedRows(), result.errorCount(), file.getOriginalFilename()));
		}
		return ApiResponse.ok(result);
	}

	@Operation(summary = "공공데이터 수동 동기화",
			description = "한국장학재단 학자금지원정보를 수동으로 동기화한다. (ADMIN 전용)")
	@PostMapping("/sync")
	public ApiResponse<ScholarshipSyncResponse> syncScholarships(@AuthenticationPrincipal String actorId) {
		ScholarshipSyncResponse result = scholarshipSyncService.sync();
		adminAuditLogService.record(UUID.fromString(actorId), AdminAction.SYNC_TRIGGER, null, null,
				"수집 %d건, 저장 %d건, 실패 %d건"
						.formatted(result.fetchedCount(), result.savedCount(), result.failedCount()));
		return ApiResponse.ok(result);
	}

	@Operation(summary = "대학 장학공지 크롤링 수집",
			description = "code 는 application.yml 의 사이트 코드(konkuk, yonsei 등) 또는 전용 수집기 코드"
					+ "(korea, sogang, skku, hanyang, cau, khu). 게시판 구조가 공통 규칙으로 묶이지 않는 대학은"
					+ " 전용 수집기로 처리하며, 양쪽에서 코드를 찾지 못하면 400. (ADMIN 전용)")
	@PostMapping("/collect/univ/{code}")
	public ApiResponse<CollectResultResponse> collectUniv(
			@AuthenticationPrincipal String actorId,
			@PathVariable String code,
			@RequestParam(defaultValue = "1") int pages) {
		// 설정 기반 수집기를 먼저 보고, 없으면 대학별 전용 수집기로 넘긴다.
		CollectResultResponse result = univNoticeCollector.collectByCode(code, pages)
				.or(() -> dedicatedNoticeCollectors.collectByCode(code, pages))
				.orElseThrow(() -> new CustomException(ErrorCode.INVALID_INPUT));
		adminAuditLogService.record(UUID.fromString(actorId), AdminAction.COLLECT_TRIGGER, null, null,
				"%s 수집 %d건, 저장 %d건".formatted(code, result.fetchedCount(), result.savedCount()));
		return ApiResponse.ok(result);
	}

	@Operation(summary = "상세페이지·첨부·포스터 자동 보완",
			description = "공공데이터가 주지 않는 상세 URL·제출서류 첨부·포스터를 검색+크롤링으로 채운다. "
					+ "신뢰도가 낮으면 반영하지 않고 건너뛴 목록으로 돌려준다. 외부 사이트를 호출하므로 "
					+ "limit 을 크게 주지 말 것. (ADMIN 전용)")
	@PostMapping("/enrich")
	public ApiResponse<EnrichmentResult> enrich(
			@AuthenticationPrincipal String actorId,
			@RequestParam(defaultValue = "20") int limit) {
		EnrichmentResult result = scholarshipEnrichmentService.enrich(limit);
		adminAuditLogService.record(UUID.fromString(actorId), AdminAction.ENRICH_TRIGGER, null, null,
				"대상 %d건, 상세URL %d건, 이미지 %d건, 첨부 %d건, 건너뜀 %d건".formatted(
						result.targetCount(), result.detailUrlFound(), result.imageSaved(),
						result.documentLinked(), result.skippedCount()));
		return ApiResponse.ok(result);
	}

	@Operation(summary = "중복 장학금 후보 탐지",
			description = """
					같은 장학금이 중복 등록된 것을 찾아 승인 큐에 올린다.
					**이 단계에서는 아무것도 병합하지 않는다.** 사람이 승인해야 실제 병합이 일어난다.

					제목을 정규화해 같은 공고일 가능성이 있는 것끼리 먼저 묶고(규칙), 묶인 그룹만
					LLM 에 넘긴다. 모든 쌍을 LLM 에 물으면 호출이 O(n^2) 로 폭발하기 때문이다.

					묶기는 **전체 공고**를 대상으로 한다(제목만 보므로 비용이 없다). 아직 검사하지
					않은 공고가 든 묶음부터 가져가므로, 밀린 만큼은 여러 번에 걸쳐 한 바퀴 돈다.

					**파라미터**
					- limit: 이번에 판정할 **묶음 수** (1~200, 기본 40). 곧 LLM 호출 수다.
					  장학금 건수가 아니라는 점에 주의. (ADMIN 전용)
					""")
	@PostMapping("/merge/detect")
	public ApiResponse<MergeDetectionResponse> detectMergeCandidates(
			@AuthenticationPrincipal String actorId,
			@RequestParam(defaultValue = "40") int limit) {
		MergeDetectionResponse result = scholarshipDedupService.detect(limit);
		adminAuditLogService.record(UUID.fromString(actorId), AdminAction.MERGE_DETECT_TRIGGER,
				null, null, "검사 %d건, 묶음 %d개, 신규후보 %d건, 실패 %d건".formatted(
						result.scannedCount(), result.groupCount(),
						result.candidateCount(), result.failedCount()));
		return ApiResponse.ok(result);
	}

	@Operation(summary = "중복 장학금 후보 목록",
			description = """
					승인 대기(PENDING) 또는 처리 완료된 병합 후보를 조회한다.
					두 장학금의 제목·기관·기간·금액·출처를 나란히 반환하므로 사람이 비교해 판단할 수 있다.

					캠퍼스만 다른 별개 모집이 후보로 올라오는 경우가 있다(실측: 복지장학금 서울/다빈치).
					승인 전에 반드시 눈으로 확인할 것. (ADMIN 전용)
					""")
	@GetMapping("/merge/candidates")
	public ApiResponse<MergeCandidateResponse> listMergeCandidates(
			@RequestParam(defaultValue = "PENDING") MergeCandidateStatus status,
			@RequestParam(required = false) MergeCandidateOrigin origin,
			@RequestParam(required = false) String keyword,
			@RequestParam(defaultValue = "0") int page,
			@RequestParam(defaultValue = "20") int size) {
		return ApiResponse.ok(scholarshipDedupService.list(status, origin, keyword, page, size));
	}

	@Operation(summary = "관리자 수기 중복 후보 생성",
			description = "두 장학금을 직접 선택해 승인 대기 큐에 올립니다. 생성만으로 병합되지 않습니다.")
	@PostMapping("/merge/candidates/manual")
	public ApiResponse<MergeCandidateResponse> createManualMergeCandidate(
			@AuthenticationPrincipal String actorId,
			@Valid @RequestBody ManualMergeCandidateRequest request) {
		MergeCandidateResponse result = scholarshipDedupService.queueManual(request);
		adminAuditLogService.record(UUID.fromString(actorId), AdminAction.MERGE_CANDIDATE_MANUAL_CREATE,
				"SCHOLARSHIP", request.primaryScholarshipId(),
				"수기 중복 후보: 유지 %d, 병합 %d".formatted(
						request.primaryScholarshipId(), request.duplicateScholarshipId()));
		return ApiResponse.ok(result);
	}

	@Operation(summary = "중복 장학금 병합 승인",
			description = """
					후보를 승인해 실제로 병합한다. **되돌리기 어려운 작업이다.**

					duplicate 를 참조하던 스크랩·자소서·신고·알림이력·추천·원본·일정이 primary 로 옮겨가고,
					duplicate 는 소프트 삭제된다(행은 남아 이력 추적 가능). 조건·서류는 재파싱으로 다시
					만들어지는 파생 데이터라 옮기지 않고 지운다.

					같은 사용자가 양쪽을 스크랩했다면 중복 행을 지운 뒤 옮긴다. 자소서는 사용자가 직접 쓴
					글이므로 중복을 지우지 않고 둘 다 남긴다. (ADMIN 전용)
					""")
	@PostMapping("/merge/candidates/{candidateId}/approve")
	public ApiResponse<MergeResultResponse> approveMerge(
			@AuthenticationPrincipal String actorId,
			@PathVariable Long candidateId) {
		UUID reviewer = UUID.fromString(actorId);
		MergeResultResponse result = scholarshipDedupService.approve(candidateId, reviewer);
		adminAuditLogService.record(reviewer, AdminAction.SCHOLARSHIP_MERGE,
				"SCHOLARSHIP", result.primaryId(), MergeAuditDetail.merged(result));
		return ApiResponse.ok(result);
	}

	@Operation(summary = "중복 후보 일괄 병합",
			description = """
					선택한 후보(1~50건)를 요청 순서대로 병합한다. **되돌릴 수 없는 작업이다.**

					실행 전에 선택 전체를 검사해, 하나라도 걸리면 아무것도 병합하지 않고 400(MERGE_BULK_CONFLICT)을
					돌려준다. 실패 응답 data.conflicts 에 후보 ID·관련 장학금 ID·사유 코드가 담긴다.
					- NOT_FOUND / NOT_PENDING / DUPLICATE_ID
					- SAME_DUPLICATE: 같은 장학금이 두 후보 이상에서 내릴 쪽
					- CHAINED_MERGE: 한 후보의 내릴 쪽이 다른 선택 후보의 유지 쪽
					- SCHOLARSHIP_DELETED: 유지 쪽이나 내릴 쪽이 이미 내려진 장학금

					검사를 통과하면 후보마다 단건 병합과 같은 로직을 **별도 트랜잭션**으로 실행한다. 한 건이 실패해도
					나머지는 계속 진행하고, 실행 중 다른 관리자가 먼저 처리한 후보는 SKIPPED 로 남긴다.
					성공한 건마다 단건 병합과 같은 감사 기록(SCHOLARSHIP_MERGE)을 남기고 요약 앞에 "일괄 병합 N건 중 k번째"를
					붙인다. (ADMIN 전용)
					""")
	@PostMapping("/merge/candidates/bulk-approve")
	public ApiResponse<MergeBulkResultResponse> bulkApproveMerge(
			@AuthenticationPrincipal String actorId,
			@RequestBody MergeBulkApproveRequest request) {
		return ApiResponse.ok(scholarshipMergeBulkService.approve(request.candidateIds(), UUID.fromString(actorId)));
	}

	@Operation(summary = "중복 후보 일괄 반려(중복 아님)",
			description = """
					선택한 후보(1~50건)를 "중복 아님"으로 반려한다. 사유 note 는 필수(공백 불가, 500자 이하)이며
					선택한 후보 전부에 같은 사유가 남는다. 단건 반려와 달리 사유를 본문으로만 받는다.

					없는 후보·이미 처리된 후보·같은 ID 중복이 있으면 아무것도 반려하지 않고 400(MERGE_BULK_CONFLICT).
					검사를 통과하면 후보마다 별도 트랜잭션으로 처리하고, 실행 중 다른 관리자가 먼저 처리한 후보는 SKIPPED.
					성공한 건마다 SCHOLARSHIP_MERGE_REJECT 감사 기록을 남긴다. (ADMIN 전용)
					""")
	@PostMapping("/merge/candidates/bulk-reject")
	public ApiResponse<MergeBulkResultResponse> bulkRejectMerge(
			@AuthenticationPrincipal String actorId,
			@RequestBody MergeBulkRejectRequest request) {
		return ApiResponse.ok(scholarshipMergeBulkService.reject(
				request.candidateIds(), request.note(), UUID.fromString(actorId)));
	}

	@Operation(summary = "중복 장학금 후보 반려",
			description = """
					중복이 아니라고 판정한다. 같은 쌍이 다음 탐지 배치에서 다시 올라오지 않는다.
					사유는 요청 본문 {"note": "..."} 으로 보낸다. 예전 콘솔 호환을 위해 쿼리 파라미터 note 도 받지만
					(본문이 있으면 본문 우선) 접근 로그에 사유가 남으므로 콘솔 수정 후 제거한다.
					실수로 반려했으면 POST /merge/candidates/{candidateId}/reopen 으로 되돌린다. (ADMIN 전용)
					""")
	@PostMapping("/merge/candidates/{candidateId}/reject")
	public ApiResponse<MergeResultResponse> rejectMerge(
			@AuthenticationPrincipal String actorId,
			@PathVariable Long candidateId,
			@RequestParam(name = "note", required = false) String legacyNote,
			@Valid @RequestBody(required = false) MergeCandidateNoteRequest request) {
		UUID reviewer = UUID.fromString(actorId);
		String note = request != null && request.note() != null ? request.note() : legacyNote;
		MergeResultResponse result = scholarshipDedupService.reject(candidateId, reviewer, note);
		adminAuditLogService.record(reviewer, AdminAction.SCHOLARSHIP_MERGE_REJECT,
				"SCHOLARSHIP", result.primaryId(), MergeAuditDetail.rejected(candidateId, result, note));
		return ApiResponse.ok(result);
	}

	@Operation(summary = "중복 후보 반려 취소",
			description = """
					반려(REJECTED)한 후보를 다시 승인 대기(PENDING)로 올린다. 두 장학금이 살아 있고 다른 대기 후보에
					들어가 있지 않아야 한다(아니면 409). 본문 {"note": "..."} 은 선택이며 감사 기록과 후보 메모에 남는다.
					(ADMIN 전용)
					""")
	@PostMapping("/merge/candidates/{candidateId}/reopen")
	public ApiResponse<MergeResultResponse> reopenMerge(
			@AuthenticationPrincipal String actorId,
			@PathVariable Long candidateId,
			@Valid @RequestBody(required = false) MergeCandidateNoteRequest request) {
		String note = request == null ? null : request.note();
		MergeResultResponse result = scholarshipDedupService.reopen(candidateId, note);
		adminAuditLogService.record(UUID.fromString(actorId), AdminAction.MERGE_CANDIDATE_REOPEN,
				"SCHOLARSHIP", result.primaryId(),
				"중복 후보 %d 반려 취소 (%d vs %d). %s".formatted(
						candidateId, result.primaryId(), result.duplicateId(), note == null ? "" : note));
		return ApiResponse.ok(result);
	}

	@Operation(summary = "대학 장학공지 LLM 파싱",
			description = """
					대학 크롤링 공고(source=UNIV_*)의 raw_html 본문을 LLM(Haiku)으로 구조화해
					scholarship 으로 정제한다. 공공데이터 포털은 응답이 이미 구조화돼 있어
					이 경로를 타지 않는다(기존 /sync 가 처리).

					**파라미터**
					- limit: 처리 건수 (1~100, 기본 20). 크레딧 소진을 막는 상한이다.
					- reparse: true 면 이미 파싱된 것까지 다시 파싱해 덮어쓴다.
					  정규식으로 잘못 파싱된 기존 데이터를 정정할 때 쓴다.
					- rawIds: 지정하면 그 공지들만 처리한다(쉼표 구분). 프롬프트 버전 필터를 건너뛰므로
					  이미 파싱한 공지도 다시 돌릴 수 있다. 추출기를 고쳐 같은 공지의 결과가
					  달라졌을 때 쓴다.
					- skipComplete: 기본 true. 이미 제목·마감일이 제대로 들어간 공고는 건너뛴다.
					  결과가 좋아질 여지가 없는 건에 크레딧을 쓰지 않기 위해서다.
					  프롬프트를 크게 바꿔 전부 다시 보고 싶을 때만 false.
					- dryRun: true 면 DB 에 쓰지 않고 결과만 반환한다.
					  응답의 beforePeriod(기존 정규식) / afterPeriod(LLM) 를 사람이 비교해
					  전환 여부를 판단하는 용도다.

					**주의**: LLM 크레딧을 소모한다. dryRun 도 호출은 실제로 일어난다. (ADMIN 전용)
					""")
	@PostMapping("/parse/univ-llm")
	public ApiResponse<NoticeParsingResponse> parseUnivNoticesWithLlm(
			@AuthenticationPrincipal String actorId,
			@RequestParam(defaultValue = "20") int limit,
			@RequestParam(defaultValue = "false") boolean reparse,
			@RequestParam(defaultValue = "false") boolean dryRun,
			@RequestParam(required = false) List<Long> rawIds,
			@RequestParam(defaultValue = "true") boolean skipComplete) {
		List<Long> picked = rawIds == null ? List.of() : rawIds;
		NoticeParsingResponse result = univNoticeLlmParsingService.parse(limit, reparse, dryRun, picked, skipComplete);
		// LLM 비용이 드는 수동 실행이다. dryRun 도 호출은 실제로 일어나므로 남긴다.
		adminAuditLogService.record(UUID.fromString(actorId), AdminAction.LLM_PARSE_TRIGGER,
				picked.size() == 1 ? "RAW_SCHOLARSHIP" : null, picked.size() == 1 ? picked.get(0) : null,
				llmRunDetail("대학 공지 LLM " + (picked.isEmpty() ? (reparse ? "재파싱" : "파싱") : "선택 재처리"),
						result, "limit=" + limit + (reparse ? " · reparse" : "") + (skipComplete ? "" : " · 완료 건 포함")
								+ (picked.isEmpty() ? "" : " · 원문 " + idList(picked))));
		return ApiResponse.ok(result);
	}

	@Operation(summary = "공공데이터 장학금 조건 보강",
			description = """
					공공데이터(KOSAF) 장학금의 자격조건·제출서류를 LLM 으로 채운다.

					제목·기간·금액은 이미 정확한 구조화 필드로 들어와 있어 건드리지 않는다.
					문제는 자격 요건이 전부 자유 텍스트라 추천 대조에 쓸 수 없다는 것이다 —
					"경기도에 주민등록상 2025.04.01 이전부터 계속 거주하는 도민" 이 통짜 문자열로만 있었다.

					대상은 **모집 중이면서 조건이 비어 있는 것**뿐이다. 마감된 3,571건은 사용자에게
					보이지 않으므로 크레딧을 쓰지 않는다.

					**주의**: LLM 크레딧을 소모한다. (ADMIN 전용)
					""")
	@PostMapping("/parse/kosaf-conditions")
	public ApiResponse<NoticeParsingResponse> parseKosafConditions(
			@AuthenticationPrincipal String actorId,
			@RequestParam(defaultValue = "20") int limit,
			@RequestParam(defaultValue = "false") boolean dryRun) {
		NoticeParsingResponse result = univNoticeLlmParsingService.parseKosafConditions(limit, dryRun);
		adminAuditLogService.record(UUID.fromString(actorId), AdminAction.KOSAF_CONDITION_TRIGGER, null, null,
				llmRunDetail("공공데이터 조건 보강", result, "limit=" + limit));
		return ApiResponse.ok(result);
	}

	@Operation(summary = "LLM 조건 구조화 추출",
			description = "수집된 공고 본문에서 지원 자격조건을 구조화한다. sync 후 실행 권장. (ADMIN 전용)")
	@PostMapping("/conditions/extract")
	public ApiResponse<ConditionExtractionResponse> extractConditions(
			@AuthenticationPrincipal String actorId) {
		ConditionExtractionResponse result = conditionExtractionService.extract();
		adminAuditLogService.record(UUID.fromString(actorId), AdminAction.CONDITION_EXTRACT_TRIGGER,
				null, null, "대상 %d건, 추출 %d건".formatted(result.targetCount(), result.extractedCount()));
		return ApiResponse.ok(result);
	}

	@Operation(summary = "공공데이터 조건 마스터 참조 채우기",
			description = """
					이미 저장된 공공데이터 조건(지역·특정자격·전공계열·지원성격)의 원문에서 마스터 라벨을
					찾아 참조를 채운다. 참조가 없으면 매칭이 전부 "판정 불가"로 넘어가므로,
					지역·자격·전공 매칭을 켜기 전에 한 번 돌려야 한다.

					**LLM 을 쓰지 않는다.** 공공데이터는 이미 필드가 나뉘어 있어 규칙으로 충분하고,
					규칙은 같은 입력에 같은 답을 내므로 몇 번을 다시 돌려도 결과가 흔들리지 않는다.
					참조가 이미 있는 조건은 건드리지 않는다(대학공지 LLM 결과를 덮어쓰지 않기 위해서다).

					**파라미터**
					- limit: 처리 건수 (1~1000, 기본 200). (ADMIN 전용)
					""")
	@PostMapping("/conditions/refs")
	public ApiResponse<ConditionRefBackfillResponse> backfillConditionRefs(
			@AuthenticationPrincipal String actorId,
			@RequestParam(defaultValue = "200") int limit) {
		ConditionRefBackfillResponse result = conditionRefBackfillService.backfill(Math.max(1, Math.min(limit, 1000)));
		adminAuditLogService.record(UUID.fromString(actorId), AdminAction.CONDITION_REF_BACKFILL,
				null, null, "대상 %d건, 채움 %d건, 참조 %d개"
						.formatted(result.targetCount(), result.filledCount(), result.refCount()));
		return ApiResponse.ok(result);
	}

	@Operation(summary = "거주 요건 조건 본문 백필",
			description = """
					거주 요건 조건이 <b>없는</b> 공고의 본문을 읽어 조건을 채운다.

					추천 관문이 알아야 하는 건 "이 공고에 거주 요건이 있는가, 어디인가" 하나인데,
					조건이 없는 공고는 막을 근거가 없어 서울 사는 사용자에게 울산·목포 장학금이 나갔다.
					제목으로 추론하면 "서울장학재단 전국 대학생 장학금" 같은 전국 공고가 사라지므로,
					근거는 본문에서만 찾는다.

                    판별은 기존 수집 규칙을 그대로 쓴다 — 지역명 단독으로는 잡지 않고
					**거주·출신·소재** 가 가까이 붙어야 잡는다. 어느 지역인지 해석하지 못하면
					아무것도 만들지 않는다.

					**먼저 dryRun=true 로 돌려 무엇이 채워질지 확인할 것.** 켠 뒤에 추천이
					비어버리는 것을 배포 후에 알아채면 늦다.

					**파라미터**
					- limit: 검사 건수 (1~2000, 기본 500)
					- dryRun: true 면 저장하지 않고 미리보기만 (기본 true). (ADMIN 전용)
					""")
	@PostMapping("/conditions/region-backfill")
	public ApiResponse<RegionConditionBackfillResponse> backfillRegionConditions(
			@AuthenticationPrincipal String actorId,
			@RequestParam(defaultValue = "500") int limit,
			@RequestParam(defaultValue = "true") boolean dryRun) {
		RegionConditionBackfillResponse result = regionConditionBackfillService.backfill(limit, dryRun);
		if (!dryRun) {
			adminAuditLogService.record(UUID.fromString(actorId), AdminAction.CONDITION_REF_BACKFILL,
					null, null, "거주요건 백필 — 검사 %d건, 근거발견 %d건, 채움 %d건, 해석실패 %d건"
							.formatted(result.scanned(), result.matched(), result.filled(), result.unresolved()));
		}
		return ApiResponse.ok(result);
	}

	@Operation(summary = "장학금 수기 등록",
			description = "주최사 제보 등 수집이 놓친 공고를 직접 등록한다. "
					+ "동기화 배치가 덮어쓰지 않도록 별도 출처(MANUAL)로 저장된다. (ADMIN 전용)")
	@PostMapping("/manual")
	public ResponseEntity<ApiResponse<ScholarshipManualResponse>> createManual(
			@AuthenticationPrincipal String actorId,
			@Valid @RequestBody ScholarshipManualRequest.Create request) {
		ScholarshipManualResponse result = scholarshipManualService.create(request);
		adminAuditLogService.recordChange(UUID.fromString(actorId), AdminAction.SCHOLARSHIP_CREATE,
				"SCHOLARSHIP", result.scholarshipId(), result.title(), null, createdSnapshot(result.scholarshipId()));
		return ResponseEntity.status(201).body(ApiResponse.ok(result));
	}

	@Operation(summary = "장학금 통합 수기 등록",
			description = """
					장학금 기본정보와 함께 원문(raw_scholarship), 자격·우대조건 및 마스터 참조,
					제출서류, 제출방식·연락처·자기소개서·면접 정보를 한 번에 저장합니다.

					조건의 refLabels는 화면에서 선택한 지역·전공 등의 이름이며, 서버가 실제 마스터 ID·코드로
					변환합니다. imageSourceUrl이 있으면 DB 트랜잭션 종료 후 이미지를 S3에 저장하고 image 테이블에
					연결합니다. 이미지 저장 실패는 장학금 등록을 취소하지 않고 imageSaved=false로 알립니다.
					timeline 을 보내면 선발 일정도 함께 저장합니다(규칙은 통합 수기 수정과 같음). periodLocked 는 무시합니다.
					대상 학교(eligibility)를 지정하지 않으면 검수 대기로 등록돼 사용자에게 보이지 않습니다.
					(ADMIN 전용)
					""")
	@PostMapping("/manual/full")
	public ResponseEntity<ApiResponse<ScholarshipManualFullResponse>> createManualFull(
			@AuthenticationPrincipal String actorId,
			@Valid @RequestBody ScholarshipManualFullRequest request) {
		ScholarshipManualFullResponse result = scholarshipManualAggregateService.create(request);
		adminAuditLogService.recordChange(UUID.fromString(actorId), AdminAction.SCHOLARSHIP_CREATE,
				"SCHOLARSHIP", result.scholarshipId(),
				"통합 수기 등록: 원문 1, 조건 %d, 참조 %d, 서류 %d, 이미지 %s".formatted(
						result.conditionCount(), result.conditionRefCount(), result.documentCount(),
						result.imageSaved()), null, createdSnapshot(result.scholarshipId()));
		return ResponseEntity.status(201).body(ApiResponse.ok(result));
	}

	@Operation(summary = "실패 원본 수기 정제",
			description = "LLM 대신 관리자가 원본을 구조화하고 기존 raw_scholarship을 새 장학금에 연결합니다.")
	@PostMapping("/admin/raw/{rawId}/manual")
	public ResponseEntity<ApiResponse<ScholarshipManualFullResponse>> createManualFromRaw(
			@AuthenticationPrincipal String actorId,
			@PathVariable Long rawId,
			@Valid @RequestBody ScholarshipManualFullRequest request) {
		ScholarshipManualFullResponse result = scholarshipManualAggregateService.createFromRaw(rawId, request);
		adminAuditLogService.recordChange(UUID.fromString(actorId), AdminAction.SCHOLARSHIP_CREATE,
				"SCHOLARSHIP", result.scholarshipId(), "원본 #" + rawId + " 수기 정제", null,
				createdSnapshot(result.scholarshipId()));
		return ResponseEntity.status(201).body(ApiResponse.ok(result));
	}

	@Operation(summary = "장학금 통합 수기 수정",
			description = """
					장학금 기본정보·조건·참조·제출서류·선발 일정·제출방식·자소서/면접 분기를 한 번에 수정합니다. 조건과 서류는
					전달된 최종 목록으로 교체합니다(null 이면 빈 목록으로 보고 모두 지웁니다).

					선발 일정(timeline)은 다릅니다: 생략·null 이면 기존 일정 유지, [] 이면 모두 삭제, 목록이면 그 목록으로
					전체 교체(배열 순서가 표시 순서, 출처 MANUAL). 검증 실패는 TIMELINE_* 오류이며 data 에
					index(0부터)·field·maxLength 가 담깁니다.

					모집기간 수기 고정(periodLocked): 생략하면 모집 시작·마감이 현재 값과 달라질 때(분 단위 비교) 자동으로
					true 가 됩니다. 명시하면 그 값을 우선합니다 — false 는 "자동 수집 값으로 되돌리기"로, 다음 공공데이터
					동기화·대학 공지 재파싱부터 수집한 기간으로 다시 덮입니다. 고정된 동안 두 경로는 기간만 건너뜁니다.

					대상 학교·검수(eligibility): 생략하면 저장된 대상 학교를 유지합니다. 대상 학교나 조건이 바뀌면 자격 정보가
					잠기고, reviewCompleted 없이 바뀌면 검수 상태가 "확인 필요"로 내려갑니다. reviewCompleted=true 는 확정 요건을
					채울 때만 성공하고, 부족하면 ELIGIBILITY_REVIEW_BLOCKED 와 이유 목록(data.reasons)을 돌려줍니다.
					locked=false 는 "자동 수집 값으로 되돌리기"입니다. 조건의 criterion(단위·기준)을 생략하면 내용이 같은
					기존 조건의 값을 이어받고, 없으면 단위 미확인으로 둡니다.

					모집 상태는 보낸 값 그대로 저장하며 날짜로 다시 계산하지 않습니다. recruitmentStatus 를 비우면 기존
					상태를 유지합니다. 응답 statusCheck 에 마감일과의 모순(마감 지났는데 OPEN 등)이 담기니 화면에서
					경고하세요. 저장 전 확인은 GET /admin/scholarships/{id} 의 statusCheck 와 serverNow 를 씁니다.
					감사 기록 detail 에 바뀐 필드 요약이, before/after 에 필드 단위 전·후 값이 남습니다.
					""")
	@PutMapping("/manual/{scholarshipId}/full")
	public ApiResponse<ScholarshipManualFullResponse> updateManualFull(
			@AuthenticationPrincipal String actorId,
			@PathVariable Long scholarshipId,
			@Valid @RequestBody ScholarshipManualFullRequest request) {
		AdminScholarshipEditSnapshot before = AdminScholarshipEditSnapshot.from(
				scholarshipAdminOverviewService.detail(scholarshipId));
		ScholarshipManualFullResponse result = scholarshipManualAggregateService.update(scholarshipId, request);
		AdminScholarshipDetailResponse afterDetail = scholarshipAdminOverviewService.detail(scholarshipId);
		AdminScholarshipEditSnapshot after = AdminScholarshipEditSnapshot.from(afterDetail);
		adminAuditLogService.recordChange(UUID.fromString(actorId), AdminAction.SCHOLARSHIP_AGGREGATE_UPDATE,
				"SCHOLARSHIP", scholarshipId,
				"통합 수정 · " + scholarshipChangeSummarizer.summarize(before, after), before, after);
		return ApiResponse.ok(result.withStatusCheck(afterDetail.statusCheck()));
	}

	@Operation(summary = "통합 수기 등록 엑셀 양식",
			description = "장학금·조건·제출서류·이미지 4개 시트를 임시키로 연결하는 신규 등록용 xlsx 양식을 내려받습니다. (ADMIN 전용)")
	@GetMapping("/admin/manual-excel/template")
	public ResponseEntity<byte[]> manualExcelTemplate() {
		return ResponseEntity.ok()
				.header(HttpHeaders.CONTENT_DISPOSITION,
						ContentDisposition.attachment().filename("scholarship-manual-template.xlsx").toString())
				.contentType(MediaType.parseMediaType(
						"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
				.body(scholarshipManualExcelService.template());
	}

	@Operation(summary = "통합 수기 등록 엑셀 업로드",
			description = """
					4개 시트의 임시키가 같은 행을 한 장학금으로 묶어 신규 등록합니다.
					dryRun=true는 형식과 값을 검사만 하며 DB와 S3를 변경하지 않습니다.
					dryRun=false일 때 각 장학금을 통합 수기 등록 API와 같은 방식으로 저장합니다. (ADMIN 전용)
					""")
	@PostMapping("/admin/manual-excel")
	public ApiResponse<ManualExcelImportResult> importManualExcel(
			@AuthenticationPrincipal String actorId,
			@RequestPart("file") MultipartFile file,
			@RequestParam(defaultValue = "true") boolean dryRun) {
		UUID actor = UUID.fromString(actorId);
		String fileName = file.getOriginalFilename();
		// 행마다 장학금 등록 기록(등록 직후 스냅샷)을 남긴다. 작업 기록의 "등록 내용"으로 보인다.
		ManualExcelImportResult result = scholarshipManualExcelService.importFile(file, dryRun, (row, clientKey, created) ->
				adminAuditLogService.recordChange(actor, AdminAction.SCHOLARSHIP_CREATE, "SCHOLARSHIP",
						created.scholarshipId(), "엑셀 신규 등록 %d행(임시키 %s, 파일=%s): 조건 %d, 서류 %d, 이미지 %s".formatted(
								row, clientKey, fileName, created.conditionCount(), created.documentCount(),
								created.imageSaved()), null, createdSnapshot(created.scholarshipId())));
		if (!dryRun) {
			adminAuditLogService.record(UUID.fromString(actorId), AdminAction.EXCEL_IMPORT, null, null,
					"통합 신규등록 %d건, 오류 %d건, 파일=%s".formatted(
							result.createdRows(), result.errorCount(), file.getOriginalFilename()));
		}
		return ApiResponse.ok(result);
	}

	@Operation(summary = "장학금 직접 수정",
			description = "보낸 필드만 반영한다(부분 수정). 수집분·수기분 모두 대상. (ADMIN 전용)")
	@PatchMapping("/manual/{scholarshipId}")
	public ApiResponse<ScholarshipManualResponse> updateManual(
			@AuthenticationPrincipal String actorId,
			@PathVariable Long scholarshipId,
			@Valid @RequestBody ScholarshipManualRequest request) {
		ScholarshipAdminChangeResult result = scholarshipManualService.updateWithSnapshot(scholarshipId, request);
		adminAuditLogService.recordChange(UUID.fromString(actorId), AdminAction.SCHOLARSHIP_UPDATE,
				"SCHOLARSHIP", scholarshipId,
				result.response().title() + " · " + scholarshipChangeSummarizer.summarize(result.before(), result.after()),
				result.before(), result.after());
		return ApiResponse.ok(result.response());
	}

	@Operation(summary = "장학금 내리기 전 확인",
			description = """
					연결된 스크랩 수, 상태별 자소서 수, 이 장학금이 들어간 중복 후보, 제목이 같은 장학금으로 보이는
					다른 공고를 보여 줍니다. mergeSuggested=true 면 내리기보다 병합을 먼저 검토하세요 — 병합은
					스크랩·자소서를 남길 쪽으로 옮기지만 내리기는 옮기지 않습니다. (ADMIN 전용)
					""")
	@GetMapping("/admin/scholarships/{scholarshipId}/delete-check")
	public ApiResponse<ScholarshipDeleteCheckResponse> deleteCheck(@PathVariable Long scholarshipId) {
		return ApiResponse.ok(scholarshipTakedownService.check(scholarshipId));
	}

	@Operation(summary = "장학금 내리기",
			description = """
					장학금을 목록에서 내린다(soft delete). 요청 본문 {"reason": "..."} 의 사유가 필수이며, 사유와
					관리자가 감사 기록과 장학금 행에 남는다. 관리자가 내린 장학금은 다음 날 수집 배치(공공데이터
					동기화·대학 공지 재파싱)가 되살리지 않는다. (ADMIN 전용)
					""")
	@DeleteMapping("/manual/{scholarshipId}")
	public ApiResponse<Void> deleteManual(
			@AuthenticationPrincipal String actorId,
			@PathVariable Long scholarshipId,
			@Valid @RequestBody(required = false) ScholarshipDeleteRequest request) {
		String reason = request == null ? null : request.reason();
		ScholarshipAdminChangeResult result = scholarshipTakedownService.delete(
				scholarshipId, UUID.fromString(actorId), reason);
		adminAuditLogService.recordChange(UUID.fromString(actorId), AdminAction.SCHOLARSHIP_DELETE,
				"SCHOLARSHIP", scholarshipId, result.response().title() + " · 사유: " + reason.trim(),
				result.before(), result.after());
		return ApiResponse.ok();
	}

	@Operation(summary = "내린 장학금 복원",
			description = """
					내린 장학금을 다시 목록에 올린다. 노출 여부는 현재 모집 상태를 따른다(마감 공고는 복원해도 마감).
					병합으로 내린 쪽은 복원할 수 없다(409). 본문 {"reason": "..."} 은 선택. (ADMIN 전용)
					""")
	@PostMapping("/manual/{scholarshipId}/restore")
	public ApiResponse<ScholarshipManualResponse> restoreManual(
			@AuthenticationPrincipal String actorId,
			@PathVariable Long scholarshipId,
			@Valid @RequestBody(required = false) ScholarshipDeleteRequest request) {
		ScholarshipAdminChangeResult result = scholarshipTakedownService.restore(scholarshipId, UUID.fromString(actorId));
		String reason = request == null || request.reason() == null || request.reason().isBlank()
				? "" : " · 사유: " + request.reason().trim();
		adminAuditLogService.recordChange(UUID.fromString(actorId), AdminAction.SCHOLARSHIP_RESTORE,
				"SCHOLARSHIP", scholarshipId, result.response().title() + reason, result.before(), result.after());
		return ApiResponse.ok(result.response());
	}

	@Operation(summary = "오등록 신고 목록",
			description = "status 미지정 시 전체를 최신순으로 준다. (ADMIN 전용)")
	@GetMapping("/reports")
	public ApiResponse<Page<ScholarshipReportResponse>> reports(
			@RequestParam(required = false) ReportStatus status,
			@RequestParam(required = false) ReportReason reason,
			@RequestParam(required = false) String keyword,
			Pageable pageable) {
		return ApiResponse.ok(scholarshipReportService.findAll(status, reason, keyword, pageable));
	}

	@Operation(summary = "오등록 신고 처리",
			description = "신고 상태만 바꾼다. 데이터 수정은 /manual/{id} 로 한다. (ADMIN 전용)")
	@PatchMapping("/reports/{reportId}")
	public ApiResponse<ScholarshipReportResponse> resolveReport(
			@AuthenticationPrincipal String actorId,
			@PathVariable Long reportId,
			@Valid @RequestBody ReportResolveRequest request) {
		ScholarshipReportResponse result = scholarshipReportService.resolve(reportId, request);
		adminAuditLogService.record(UUID.fromString(actorId), AdminAction.REPORT_RESOLVE,
				"REPORT", reportId, com.wishconnect.global.audit.AdminAuditDetails.resolution(String.valueOf(request.status()), request.adminNote()));
		return ApiResponse.ok(result);
	}

	/**
	 * 등록 직후 내용(통합 수정 기록과 같은 모양). 작업 기록의 "등록 내용" 화면이 쓴다. 이전 값이 없으므로 before 는 null 이고,
	 * 그래서 복구 대상도 아니다(AdminAuditRestoreService 는 before 가 있는 수정·내리기만 복구한다). 조회가 실패해도 등록은 이미
	 * 끝났으므로 감사 기록만 스냅샷 없이 남긴다.
	 */
	private AdminScholarshipEditSnapshot createdSnapshot(Long scholarshipId) {
		try {
			return AdminScholarshipEditSnapshot.from(scholarshipAdminOverviewService.detail(scholarshipId));
		} catch (RuntimeException e) {
			log.warn("[AdminAudit] 등록 스냅샷 조회 실패 scholarshipId={} : {}", scholarshipId, e.toString());
			return null;
		}
	}

	/** LLM 수동 실행 요약. 예: "대학 공지 LLM 선택 재처리 · 대상 3 · 정제 2 · 건너뜀 0 · 실패 1 · limit=3 · 원문 #1, #2" */
	private static String llmRunDetail(String what, NoticeParsingResponse result, String options) {
		return "%s%s · 대상 %d · 정제 %d · 건너뜀 %d · 실패 %d · %s".formatted(what, result.dryRun() ? "(dryRun)" : "",
				result.targetCount(), result.parsedCount(), result.skippedCount(), result.failedCount(), options);
	}

	private static String idList(List<Long> ids) {
		List<String> shown = ids.stream().limit(30).map(id -> "#" + id).toList();
		return String.join(", ", shown) + (ids.size() > 30 ? " 외 " + (ids.size() - 30) + "건" : "");
	}
}
