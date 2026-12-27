package com.wishconnect.domain.scholarship.dto;

import com.wishconnect.domain.scholarship.entity.RecruitmentStatus;
import com.wishconnect.domain.scholarship.entity.TargetSchoolScope;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.DataStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.data.domain.Page;

@Schema(description = "이미 공개된 공고 중 자격 정보를 다시 봐야 하는 것")
public record ScholarshipRecheckResponse(
		@Schema(description = "대상 학교를 모르는 공개 공고 수") long targetSchoolUnknownCount,
		@Schema(description = "자격 검수를 마치지 않은 공개 공고 수(위와 겹칠 수 있다)") long reviewRequiredCount,
		@Schema(description = "요청한 사유에 해당하는 목록") Page<Item> items
) {

	@Schema(description = "재점검 대상 공고")
	public record Item(
			Long scholarshipId, String title, String provider, RecruitmentStatus recruitmentStatus,
			LocalDateTime applicationEndAt,
			@Schema(description = "TARGET_SCHOOL_UNKNOWN, ELIGIBILITY_REVIEW_REQUIRED") List<String> issues,
			TargetSchoolScope targetSchoolScope, DataStatus eligibilityDataStatus,
			@Schema(description = "숨기면 목록에서 이 공고가 사라지는 스크랩 수") long scrapCount,
			@Schema(description = "이 공고에 연결된 자소서 수(완료하지 않은 것)") long openEssayCount
	) {
	}
}
