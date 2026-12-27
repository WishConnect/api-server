package com.wishconnect.domain.scholarship.eligibility;

import static com.wishconnect.domain.scholarship.eligibility.EligibilityFixtures.condition;
import static com.wishconnect.domain.scholarship.eligibility.EligibilityFixtures.gpa;
import static com.wishconnect.domain.scholarship.eligibility.EligibilityFixtures.notice;
import static com.wishconnect.domain.scholarship.eligibility.EligibilityFixtures.requiredGpa;
import static com.wishconnect.domain.scholarship.eligibility.EligibilityFixtures.requiredIncome;
import static com.wishconnect.domain.scholarship.eligibility.EligibilityFixtures.scholarship;
import static org.assertj.core.api.Assertions.assertThat;

import com.wishconnect.domain.scholarship.dto.CuratedScholarshipResponse.ScholarshipCard;
import com.wishconnect.domain.scholarship.eligibility.EligibilityFixtures.Notice;
import com.wishconnect.domain.scholarship.entity.ConditionNecessity;
import com.wishconnect.domain.scholarship.entity.ConditionOperator;
import com.wishconnect.domain.scholarship.entity.ConditionRef;
import com.wishconnect.domain.scholarship.entity.ConditionType;
import com.wishconnect.domain.scholarship.entity.Scholarship;
import com.wishconnect.domain.user.entity.UserProfile;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 이슈 #226 회귀 — 추천 순위와 문구.
 *
 * <p><b>지금의 잘못된 결과</b>를 단언한다. 고친 작업은 단언을 "고친 뒤 기대 결과"로 바꾼다.
 */
class RankingAndMessageRegressionTest {

	private static final String MOSTLY_ELIGIBLE = "지원 자격이 대부분 맞습니다";
	private static final long INTEREST_ID = 7L;

	@Test
	@DisplayName("현재: 필수 소득이 미확인이고 관심 분야만 맞는 공고(84점)가 필수 성적을 충족한 공고(64점)보다 위다")
	void unverifiedOutranksSatisfied() {
		Scholarship unverified = scholarship(1L, "소득 미확인", "가상재단A");
		Scholarship satisfied = scholarship(2L, "성적 충족", "가상재단B");
		List<ScholarshipCard> featured = RecommendationHarness.onboarded(
						UserProfile.builder().cumulativeGpa(gpa("3.80")).build(),
						notice(unverified, requiredIncome(unverified),
								condition(unverified, ConditionType.FINANCIAL_AID_TYPE, ConditionNecessity.PREFERRED,
										"등록금 지원", ConditionOperator.EQ, null, null, ConditionRef.ofId(INTEREST_ID))),
						notice(satisfied, requiredGpa(satisfied, "평점 3.0 이상")))
				.withInterest(INTEREST_ID).curate().featured();

		// 고친 뒤 기대 결과: 1번은 NEEDS_VERIFICATION 이라 상단 추천에서 빠지고 2번만 남는다.
		assertThat(featured).extracting(ScholarshipCard::scholarshipId).containsExactly(1L, 2L);
		assertThat(featured).extracting(ScholarshipCard::matchScore).containsExactly(84, 64);
		// 고친 뒤 기대 결과: 필수 조건이 미확인인 1번에는 이 문구가 붙지 않는다.
		assertThat(featured.get(0).matchReasons()).contains(MOSTLY_ELIGIBLE);
	}

	@Test
	@DisplayName("현재: #1831 재학 조건이 미확인이고 소속 조건이 빠졌는데 자격이 대부분 맞는다고 안내한다")
	void notice1831Message() {
		// 고친 뒤 기대 결과: NEEDS_VERIFICATION 이므로 이 문구가 붙지 않는다.
		assertThat(reasonsOf(EligibilityFixtures.notice1831())).contains(MOSTLY_ELIGIBLE);
	}

	@Test
	@DisplayName("현재: #1794 필수 5개 중 1개만 확인됐는데 자격이 대부분 맞는다고 안내한다")
	void notice1794Message() {
		// 고친 뒤 기대 결과: NEEDS_VERIFICATION 이므로 이 문구가 붙지 않는다.
		assertThat(reasonsOf(EligibilityFixtures.notice1794())).contains(MOSTLY_ELIGIBLE);
	}

	private static List<String> reasonsOf(Notice notice) {
		return RecommendationHarness.onboarded(EligibilityFixtures.issueProfile(), notice)
				.curate().featured().get(0).matchReasons();
	}
}
