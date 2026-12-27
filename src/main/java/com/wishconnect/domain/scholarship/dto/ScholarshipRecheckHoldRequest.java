package com.wishconnect.domain.scholarship.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;

@Schema(description = "고른 공개 공고를 검수 대기로 돌리는 요청")
public record ScholarshipRecheckHoldRequest(
		@Schema(description = "관리자가 고른 장학금 ID. 한 번에 100건까지")
		@NotEmpty @Size(max = 100) List<@NotNull Long> scholarshipIds,
		@Schema(description = "생략하거나 true 면 미리보기만 한다. false 를 보내야 실제로 숨긴다")
		Boolean dryRun
) {
	public boolean preview() {
		return !Boolean.FALSE.equals(dryRun);
	}
}
