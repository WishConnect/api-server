package com.wishconnect.domain.scholarship.util;

import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.DataStatus;
import com.wishconnect.domain.scholarship.entity.RecruitmentStatus;
import com.wishconnect.domain.scholarship.entity.Scholarship;
import com.wishconnect.domain.scholarship.entity.TargetSchoolScope;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.springframework.util.StringUtils;

/**
 * 장학금 한 건의 데이터 이상 판정. 관리자 "데이터 이상" 목록과 검수 대기 자동 해제가 같은 규칙을 쓴다.
 *
 * <p>목록 화면은 같은 규칙을 Criteria 조건으로도 갖고 있다({@code ScholarshipAdminOverviewService}).
 * 규칙을 바꾸면 두 곳을 함께 고친다.
 */
public final class ScholarshipAnomalies {

	/** 지원 대상 학교를 원문에서 확인하지 못함. */
	public static final String TARGET_SCHOOL_UNKNOWN = "TARGET_SCHOOL_UNKNOWN";
	/** 자격 조건을 원문으로 확정하지 못함. */
	public static final String ELIGIBILITY_REVIEW_REQUIRED = "ELIGIBILITY_REVIEW_REQUIRED";
	/** 원문 검증이 끝난 상태. 나머지는 검수가 필요하다. */
	public static final Set<DataStatus> REVIEWED_STATUSES = Set.of(DataStatus.EXTRACTED, DataStatus.NO_RESTRICTIONS);

	private ScholarshipAnomalies() {
	}

	/**
	 * 자격 정보에서 빠진 것. 공개 여부와 무관하게 판단한다.
	 *
	 * <p>{@link #of} 는 이 사유를 검수 대기 공고에만 붙인다. 기존 공개 공고는 모두 미확인으로 시작하므로
	 * 그대로 붙이면 전체가 이상 목록에 오른다. 공개 공고는 재점검 화면이 따로 보여 준다.
	 */
	public static List<String> eligibilityIssues(Scholarship value) {
		List<String> result = new ArrayList<>();
		if (value.getTargetSchoolScope() == TargetSchoolScope.UNKNOWN) result.add(TARGET_SCHOOL_UNKNOWN);
		if (!REVIEWED_STATUSES.contains(value.getEligibilityDataStatus())) result.add(ELIGIBILITY_REVIEW_REQUIRED);
		return List.copyOf(result);
	}

	/**
	 * @param hasCondition 자격 조건 행이 하나라도 있는지. 조회가 필요해 호출측이 넘긴다.
	 * @return 이상 유형 코드 목록. 비어 있으면 이상 없음
	 */
	public static List<String> of(Scholarship value, boolean hasCondition) {
		List<String> result = new ArrayList<>();
		if (!StringUtils.hasText(value.getTitle())) result.add("EMPTY_TITLE");
		if (!StringUtils.hasText(value.getProvider())) result.add("MISSING_PROVIDER");
		if (value.getApplicationStartAt() != null && value.getApplicationEndAt() != null
				&& value.getApplicationStartAt().isAfter(value.getApplicationEndAt())) result.add("DATE_REVERSED");
		if (value.getRecruitmentStatus() == RecruitmentStatus.OPEN && value.getApplicationEndAt() != null
				&& value.getApplicationEndAt().isBefore(LocalDateTime.now())) result.add("OPEN_BUT_ENDED");
		boolean recruiting = value.getRecruitmentStatus() == RecruitmentStatus.OPEN
				|| value.getRecruitmentStatus() == RecruitmentStatus.ALWAYS_OPEN;
		if (recruiting && !StringUtils.hasText(value.getHomepageUrl()) && !StringUtils.hasText(value.getDetailUrl())) {
			result.add("MISSING_LINK");
		}
		if (recruiting && !hasCondition) result.add("MISSING_CONDITION");
		if (value.isReviewHeld()) result.addAll(eligibilityIssues(value));
		return List.copyOf(result);
	}
}
