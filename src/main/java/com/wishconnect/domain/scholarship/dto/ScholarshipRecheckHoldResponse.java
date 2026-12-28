package com.wishconnect.domain.scholarship.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

@Schema(description = "검수 대기 전환 미리보기 또는 결과")
public record ScholarshipRecheckHoldResponse(
		@Schema(description = "true 면 미리보기라 아무것도 바뀌지 않았다") boolean dryRun,
		@Schema(description = "검수 대기로 돌릴(돌린) 공고") List<ScholarshipRecheckResponse.Item> held,
		@Schema(description = "대상이 아니라 건너뛴 공고") List<Skipped> skipped,
		@Schema(description = "영향받는 스크랩 수 합계") long scrapCount,
		@Schema(description = "영향받는 미완료 자소서 수 합계") long openEssayCount
) {
	@Schema(description = "건너뛴 이유. NOT_FOUND 없거나 내려감 / ALREADY_HELD 이미 검수 대기 / NO_ISSUE 자격 정보 확인 끝남")
	public record Skipped(Long scholarshipId, String reason) {
	}
}
