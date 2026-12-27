package com.wishconnect.domain.scholarship.eligibility;

import static com.wishconnect.domain.scholarship.eligibility.EligibilityFixtures.condition;
import static com.wishconnect.domain.scholarship.eligibility.EligibilityFixtures.gpa;
import static com.wishconnect.domain.scholarship.eligibility.EligibilityFixtures.notice;
import static com.wishconnect.domain.scholarship.eligibility.EligibilityFixtures.requiredIncome;
import static com.wishconnect.domain.scholarship.eligibility.EligibilityFixtures.scholarship;
import static org.assertj.core.api.Assertions.assertThat;

import com.wishconnect.domain.scholarship.dto.CuratedScholarshipResponse;
import com.wishconnect.domain.scholarship.dto.CuratedScholarshipResponse.ScholarshipCard;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.AcademicPeriod;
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
 * <p>확인하지 못한 공고가 확정 추천보다 위에 오거나 자격이 맞는다고 안내되면 안 된다.
 */
class RankingAndMessageRegressionTest {

	private static final String MOSTLY_ELIGIBLE = "지원 자격이 대부분 맞습니다";
	private static final long INTEREST_ID = 7L;

	@Test
	@DisplayName("필수 소득이 미확인인 공고는 관심 분야가 맞아도 상단 추천에 없고, 자격이 맞는다고 안내하지 않는다")
	void unverifiedDoesNotOutrankSatisfied() {
		Scholarship unverified = scholarship(1L, "소득 미확인", "가상재단A");
		Notice unverifiedNotice = notice(unverified, requiredIncome(unverified),
				condition(unverified, ConditionType.FINANCIAL_AID_TYPE, ConditionNecessity.PREFERRED,
						"등록금 지원", ConditionOperator.EQ, null, null, ConditionRef.ofId(INTEREST_ID)));
		Notice satisfiedNotice = notice(scholarship(2L, "성적 충족", "가상재단B"));
		CuratedScholarshipResponse curated = RecommendationHarness.onboarded(
						UserProfile.builder().semesterGpa(gpa("3.80")).build(), unverifiedNotice, satisfiedNotice)
				.verified(satisfiedNotice, VerifiedCriteria.extracted(
						VerifiedCriteria.gpa("g", AcademicPeriod.PREVIOUS_SEMESTER, "4.5")))
				.withInterest(INTEREST_ID).curate();

		assertThat(curated.featured()).extracting(ScholarshipCard::scholarshipId).containsExactly(2L);
		assertThat(curated.featured().get(0).matchReasons()).contains(MOSTLY_ELIGIBLE);
		assertThat(curated.needsVerificationScholarships()).singleElement().satisfies(card -> {
			assertThat(card.scholarshipId()).isEqualTo(1L);
			assertThat(card.matchReasons()).noneMatch(reason -> reason.startsWith("지원 자격이"));
		});
	}

	@Test
	@DisplayName("#1831·#1794 처럼 필수 조건이 미확인인 공고에는 자격이 맞는다는 문구가 붙지 않는다")
	void noEligibilityMessageForUnverified() {
		for (Notice notice : List.of(EligibilityFixtures.notice1831(), EligibilityFixtures.notice1794())) {
			assertThat(RecommendationHarness.onboarded(EligibilityFixtures.issueProfile(), notice)
					.curate().needsVerificationScholarships()).singleElement()
					.satisfies(card -> assertThat(card.matchReasons())
							.noneMatch(reason -> reason.startsWith("지원 자격이")));
		}
	}
}
