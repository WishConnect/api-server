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
import java.util.ArrayList;
import java.util.List;
import java.util.stream.LongStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 이슈 #226 회귀 — 추천 순위와 문구.
 *
 * <p>확인하지 못한 공고가 확정 추천보다 위에 오거나 자격이 맞는다고 안내되면 안 된다.
 */
class RankingAndMessageRegressionTest {

	private static final String ALL_REQUIRED_MET = "필수 자격을 모두 충족합니다";
	private static final String SOURCE_UNVERIFIED = "공고의 지원 자격을 아직 확인하지 못했습니다. 원문을 확인해 주세요";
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
		assertThat(curated.featured().get(0).matchReasons()).contains(ALL_REQUIRED_MET);
		assertThat(curated.needsVerificationScholarships()).singleElement().satisfies(card -> {
			assertThat(card.scholarshipId()).isEqualTo(1L);
			assertThat(card.matchScore()).isZero();
			assertThat(card.matchReasons()).containsExactly(SOURCE_UNVERIFIED);
		});
	}

	@Test
	@DisplayName("#1831·#1794 처럼 필수 조건이 미확인인 공고에는 자격이 맞는다는 문구가 붙지 않는다")
	void noEligibilityMessageForUnverified() {
		for (Notice notice : List.of(EligibilityFixtures.notice1831(), EligibilityFixtures.notice1794())) {
			assertThat(RecommendationHarness.onboarded(EligibilityFixtures.issueProfile(), notice)
					.curate().needsVerificationScholarships()).singleElement()
					.satisfies(card -> assertThat(card.matchReasons())
							.containsExactly(SOURCE_UNVERIFIED));
		}
	}

	@Test
	@DisplayName("원문은 확인했지만 소득을 입력하지 않았으면, 맞은 성적이 아니라 확인할 소득을 안내한다")
	void explainsMissingIncome() {
		Notice notice = notice(scholarship(1L, "소득·성적 장학금", "가상재단"));
		RecommendationHarness harness = RecommendationHarness.onboarded(
				UserProfile.builder().semesterGpa(gpa("3.80")).build(), notice)
				.verified(notice, VerifiedCriteria.extracted(
						VerifiedCriteria.gpa("g", AcademicPeriod.PREVIOUS_SEMESTER, "4.5"),
						VerifiedCriteria.incomeAtMost("i", 8)));
		List<String> expected = List.of("프로필 정보만으로는 소득분위 조건을 확인할 수 없습니다");

		assertThat(harness.curate().needsVerificationScholarships()).singleElement()
				.satisfies(card -> assertThat(card.matchReasons()).isEqualTo(expected));
		assertThat(harness.detail(notice).matchReasons()).isEqualTo(expected);
	}

	@Test
	@DisplayName("관심 분야가 맞아도 자격이 없는 공고는 추천하지 않는다")
	void interestDoesNotRescueIneligible() {
		Notice notice = notice(scholarship(1L, "소득 초과", "가상재단"));
		RecommendationHarness harness = RecommendationHarness.onboarded(
				UserProfile.builder().incomeLevel(9).build(), notice)
				.verified(notice, VerifiedCriteria.extracted(VerifiedCriteria.incomeAtMost("i", 3),
						VerifiedCriteria.financialAid("aid", INTEREST_ID)))
				.withInterest(INTEREST_ID);
		CuratedScholarshipResponse curated = harness.curate();

		assertThat(curated.featured()).isEmpty();
		assertThat(curated.otherScholarships()).isEmpty();
		assertThat(harness.notificationTargets(20)).isEmpty();
		assertThat(curated.ineligibleScholarships()).singleElement().satisfies(card -> {
			assertThat(card.matchScore()).isZero();
			assertThat(card.matchReasons()).doesNotContain(ALL_REQUIRED_MET);
		});
	}

	@Test
	@DisplayName("한 기관 공고가 몰려도 추천과 알림에서 세 번 연달아 나오지 않고, 페이지를 넘겨도 빠지거나 겹치지 않는다")
	void spreadsProvidersAcrossPages() {
		// 1~8번은 한 기관, 9~12번은 서로 다른 기관이다. 점수가 모두 같아 흩지 않으면 1~8번이 앞을 덮는다.
		Notice[] notices = LongStream.rangeClosed(1, 12)
				.mapToObj(id -> notice(scholarship(id, "공고" + id, id <= 8 ? "가상대학교" : "가상재단" + id)))
				.toArray(Notice[]::new);
		RecommendationHarness harness = RecommendationHarness.onboarded(UserProfile.builder().build(), notices);
		for (Notice notice : notices) {
			harness.verified(notice, VerifiedCriteria.noRestrictions());
		}

		List<Long> featured = ids(harness.curate().featured());
		assertThat(featured).hasSize(12).doesNotHaveDuplicates().startsWith(1L, 2L, 9L, 3L, 4L, 10L);
		assertThat(harness.notificationTargets(20)).isEqualTo(featured);

		List<Long> paged = new ArrayList<>();
		for (int page = 1; page <= 3; page++) {
			paged.addAll(ids(harness.curate(page, 3).otherScholarships()));
		}
		assertThat(paged).doesNotHaveDuplicates()
				.containsExactlyInAnyOrderElementsOf(featured.subList(5, 12))
				.isEqualTo(ids(harness.curate(1, 20).otherScholarships()));
	}

	private static List<Long> ids(List<ScholarshipCard> cards) {
		return cards.stream().map(ScholarshipCard::scholarshipId).toList();
	}
}
