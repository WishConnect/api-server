package com.wishconnect.domain.scholarship.controller;

import com.wishconnect.domain.scholarship.dto.ScholarshipRecheckHoldRequest;
import com.wishconnect.domain.scholarship.dto.ScholarshipRecheckHoldResponse;
import com.wishconnect.domain.scholarship.dto.ScholarshipRecheckResponse;
import com.wishconnect.domain.scholarship.service.ScholarshipRecheckService;
import com.wishconnect.global.audit.AdminAction;
import com.wishconnect.global.audit.AdminAuditLogService;
import com.wishconnect.global.common.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** ADMIN 전용. {@code /api/v1/scholarships/admin/**} 경로 규칙으로 막는다. */
@Tag(name = "Scholarship Recheck", description = "공개된 공고의 대상 학교·자격 정보 재점검(ADMIN 전용)")
@RestController
@RequestMapping("/api/v1/scholarships/admin/recheck")
@RequiredArgsConstructor
public class ScholarshipRecheckController {

	private final ScholarshipRecheckService scholarshipRecheckService;
	private final AdminAuditLogService adminAuditLogService;

	@Operation(summary = "공개 공고 재점검 목록",
			description = """
					사용자에게 보이는 공고 중 대상 학교를 모르는 것(issue=TARGET_SCHOOL_UNKNOWN)이나 자격 검수를 마치지
					않은 것(issue=ELIGIBILITY_REVIEW_REQUIRED)을 건수, 스크랩 수, 미완료 자소서 수와 함께 돌려준다.
					activeOnly=true(기본)면 모집 중인 공고만 본다. 조회만 하며 아무것도 숨기지 않는다.""")
	@GetMapping
	public ApiResponse<ScholarshipRecheckResponse> list(
			@RequestParam(defaultValue = "TARGET_SCHOOL_UNKNOWN") String issue,
			@RequestParam(defaultValue = "true") boolean activeOnly,
			@RequestParam(defaultValue = "0") int page,
			@RequestParam(defaultValue = "20") int size) {
		return ApiResponse.ok(scholarshipRecheckService.list(issue, activeOnly, page, size));
	}

	@Operation(summary = "고른 공개 공고를 검수 대기로 전환",
			description = """
					기본은 미리보기(dryRun)라 DB 를 바꾸지 않는다. dryRun=false 를 보내야 실제로 숨긴다.
					숨기면 추천·검색뿐 아니라 사용자의 스크랩과 자소서 목록에서도 이 공고가 보이지 않는다.
					대상 학교를 지정하고 검수를 마친 뒤 [공개] 하면 다시 보인다.""")
	@PostMapping("/hold")
	public ApiResponse<ScholarshipRecheckHoldResponse> hold(
			@AuthenticationPrincipal String actorId,
			@Valid @RequestBody ScholarshipRecheckHoldRequest request) {
		ScholarshipRecheckHoldResponse result =
				scholarshipRecheckService.hold(request.scholarshipIds(), request.preview());
		if (!result.dryRun()) {
			result.held().forEach(item -> adminAuditLogService.record(UUID.fromString(actorId),
					AdminAction.SCHOLARSHIP_HOLD, "SCHOLARSHIP", item.scholarshipId(),
					"재점검으로 검수 대기 전환: " + item.title() + " · 사유 " + String.join(", ", item.issues())
							+ " · 스크랩 " + item.scrapCount() + "건, 미완료 자소서 " + item.openEssayCount() + "건"));
		}
		return ApiResponse.ok(result);
	}
}
