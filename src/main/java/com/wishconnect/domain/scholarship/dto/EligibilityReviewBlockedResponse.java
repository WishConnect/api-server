package com.wishconnect.domain.scholarship.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

@Schema(description = "검수 완료를 막은 이유(실패 응답 data)")
public record EligibilityReviewBlockedResponse(List<String> reasons) {
}
