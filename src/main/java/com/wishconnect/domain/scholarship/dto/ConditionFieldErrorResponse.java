package com.wishconnect.domain.scholarship.dto;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "지원 조건 검증 실패 위치(실패 응답 data)")
public record ConditionFieldErrorResponse(
		@Schema(description = "0부터 센 행 번호") int index,
		@Schema(description = "필드명(metric, gpaScale 등)") String field,
		@Schema(description = "고칠 내용") String reason
) {
}
