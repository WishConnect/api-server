package com.wishconnect.domain.scholarship.eligibility;

import static com.wishconnect.domain.scholarship.eligibility.EligibilityFixtures.condition;
import static com.wishconnect.domain.scholarship.eligibility.EligibilityFixtures.gpa;
import static com.wishconnect.domain.scholarship.eligibility.EligibilityFixtures.notice;
import static com.wishconnect.domain.scholarship.eligibility.EligibilityFixtures.requiredGpa;
import static com.wishconnect.domain.scholarship.eligibility.EligibilityFixtures.requiredIncome;
import static com.wishconnect.domain.scholarship.eligibility.EligibilityFixtures.scholarship;
import static org.assertj.core.api.Assertions.assertThat;

import com.wishconnect.domain.scholarship.dto.CuratedScholarshipResponse;
import com.wishconnect.domain.scholarship.dto.CuratedScholarshipResponse.ScholarshipCard;
import com.wishconnect.domain.scholarship.dto.CuratedViewMode;
import com.wishconnect.domain.scholarship.eligibility.EligibilityFixtures.Notice;
import com.wishconnect.domain.scholarship.entity.ConditionNecessity;
import com.wishconnect.domain.scholarship.entity.ConditionOperator;
import com.wishconnect.domain.scholarship.entity.ConditionRef;
import com.wishconnect.domain.scholarship.entity.ConditionType;
import com.wishconnect.domain.scholarship.entity.Scholarship;
import com.wishconnect.domain.scholarship.service.ScholarshipRecommendationService.ConditionJudgement;
import com.wishconnect.domain.scholarship.util.ConditionMatcher.Result;
import com.wishconnect.domain.user.entity.UserProfile;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * 이슈 #226 회귀 — 자격 판정과 화면.
 *
 * <p><b>지금의 잘못된 결과</b>를 단언한다. 고친 작업은 단언을 "고친 뒤 기대 결과"로 바꾼다.
 * 기대 결과의 ELIGIBLE·INELIGIBLE 은 원문 검증이 끝난 공고({@code EXTRACTED})를 전제로 한다.
 * 검증 전({@code UNVERIFIED}) 공고는 조건 판정과 무관하게 NEEDS_VERIFICATION 이다.
 */
class EligibilityAndViewRegressionTest {

	@Nested
	@DisplayName("확인하지 못한 자격을 지원 가능으로 처리한다")
	class UnverifiedIsEligible {

		@Test
		@DisplayName("현재: 경희대 학생에게 학교가 빈 건국대 전용 공고가 추천된다")
		void otherSchoolNoticeWithoutSchool() {
			Notice konkukOnly = notice(scholarship(1L, "건국대학교 재학생 장학금", "건국대학교 총동문회"));

			// 고친 뒤 기대 결과: 대상 학교가 빠진 공고라 공개 단계에서 막힌다. 판정기에 들어오면 NEEDS_VERIFICATION.
			// 관리자가 대상 학교를 건국대로 채운 뒤에는 INELIGIBLE. 어느 경우든 상단 추천과 건수에서 빠진다.
			assertRecommendedAsEligible(
					UserProfile.builder().school(EligibilityFixtures.KYUNGHEE).build(), konkukOnly);
		}

		@Test
		@DisplayName("현재: 조건이 0개인 공고가 지원 가능이다")
		void noConditions() {
			// 고친 뒤 기대 결과: NEEDS_VERIFICATION. 원문에서 "제한 없음" 근거를 확인한 NO_RESTRICTIONS 만 ELIGIBLE.
			assertRecommendedAsEligible(UserProfile.builder().build(),
					notice(scholarship(1L, "조건 없는 공고", "가상재단")));
		}

		@Test
		@DisplayName("현재: 필수 조건이 전부 UNKNOWN 인 공고가 지원 가능이다")
		void everyRequiredConditionUnknown() {
			Scholarship target = scholarship(1L, "소득·추천 필요", "가상재단");
			Notice unknownOnly = notice(target, requiredIncome(target),
					condition(target, ConditionType.RECOMMENDATION_REQUIRED, ConditionNecessity.REQUIRED, "학교장 추천서"));
			UserProfile profile = UserProfile.builder().build();

			assertThat(RecommendationHarness.onboarded(profile, unknownOnly).judge(unknownOnly))
					.extracting(ConditionJudgement::result).containsOnly(Result.UNKNOWN);
			// 고친 뒤 기대 결과: NEEDS_VERIFICATION. 탐색은 되지만 상단 추천과 지원 가능 건수에서 빠진다.
			assertRecommendedAsEligible(profile, unknownOnly);
		}
	}

	@Nested
	@DisplayName("우대 조건 불일치가 공고를 숨긴다")
	class PreferredMismatchHidesNotice {

		@Test
		@DisplayName("현재: 필수 성적은 충족하고 학교 우대만 불일치해도 모든 목록에서 사라진다")
		void preferredSchool() {
			Scholarship target = scholarship(1L, "건국대 우대 장학금", "가상재단");
			assertHiddenEverywhere(notice(target, requiredGpa(target, "평점 3.0 이상"),
					condition(target, ConditionType.UNIVERSITY_TYPE, ConditionNecessity.PREFERRED,
							"건국대학교 재학생 우대")));
		}

		@Test
		@DisplayName("현재: 필수 성적은 충족하고 지역 우대만 불일치해도 모든 목록에서 사라진다")
		void preferredRegion() {
			Scholarship target = scholarship(1L, "서울 거주 우대 장학금", "가상재단");
			assertHiddenEverywhere(notice(target, requiredGpa(target, "평점 3.0 이상"),
					condition(target, ConditionType.REGION_RESIDENCY, ConditionNecessity.PREFERRED, "서울 거주자 우대",
							ConditionOperator.EQ, null, null,
							ConditionRef.ofId(EligibilityFixtures.SEOUL.getId()))));
		}

		private void assertHiddenEverywhere(Notice notice) {
			UserProfile profile = UserProfile.builder()
					.school(EligibilityFixtures.KYUNGHEE)
					.region(EligibilityFixtures.BUSAN)
					.cumulativeGpa(gpa("3.80"))
					.build();
			RecommendationHarness harness = RecommendationHarness.onboarded(profile, notice);

			assertThat(harness.judge(notice)).extracting(ConditionJudgement::result)
					.containsExactly(Result.MATCH, Result.MISMATCH);
			// 고친 뒤 기대 결과: ELIGIBLE. 추천과 지원 가능 건수에 포함되고 우대 가점만 받지 않는다.
			CuratedScholarshipResponse response = harness.curate();
			assertThat(response.featured()).isEmpty();
			assertThat(response.featuredCount()).isZero();
			assertThat(response.otherScholarships()).isEmpty();
			assertThat(response.ineligibleScholarships()).isEmpty();
		}
	}

	@Nested
	@DisplayName("조건 자체를 잘못 판정한다")
	class WrongJudgement {

		@Test
		@DisplayName("현재: 직전 학기 2.5·누적 4.0 인 학생이 '직전 학기 3.0 이상' 을 충족한다")
		void cumulativeGpaReplacesPreviousSemester() {
			Scholarship target = scholarship(1L, "직전 학기 성적 장학금", "가상재단");
			Notice notice = notice(target, requiredGpa(target, "직전 학기 평점 3.0 이상"));
			UserProfile profile = UserProfile.builder().semesterGpa(gpa("2.50")).cumulativeGpa(gpa("4.00")).build();

			// 고친 뒤 기대 결과: 직전 학기 평점으로 대조해 MISMATCH, 최종 INELIGIBLE.
			// 만점 체계를 확인할 수 없으면 계약에 따라 UNKNOWN, NEEDS_VERIFICATION. 어느 쪽이든 MATCH 는 아니다.
			assertThat(judgeOnly(profile, notice)).isEqualTo(Result.MATCH);
			assertRecommendedAsEligible(profile, notice);
		}

		@ParameterizedTest(name = "저장값 {0} {1}~{2}")
		@CsvSource({"BETWEEN,3,4", "GTE,3,"})
		@DisplayName("현재: 3학년이 '2학년 이상' 을 충족하지 못한다. 규칙 파서와 LLM 파서의 저장 형태 모두 같다")
		void gradeOrAbove(ConditionOperator operator, Integer value, Integer max) {
			Scholarship target = scholarship(1L, "2학년 이상 장학금", "가상재단");
			Notice notice = notice(target, condition(target, ConditionType.GRADE_LEVEL,
					ConditionNecessity.REQUIRED, "2학년 이상", operator, value, max));
			RecommendationHarness harness = RecommendationHarness.onboarded(
					UserProfile.builder().grade("3학년").build(), notice);

			// 고친 뒤 기대 결과: MATCH, 다른 필수 조건이 없으므로 ELIGIBLE.
			assertThat(harness.judge(notice)).extracting(ConditionJudgement::result)
					.containsExactly(Result.MISMATCH);
			assertThat(harness.curate().featured()).isEmpty();
			assertThat(harness.curate().ineligibleScholarships())
					.extracting(ScholarshipCard::scholarshipId).containsExactly(1L);
		}

		@Test
		@DisplayName("현재: 서울대 학생이 서울시립대 조건을 충족한다")
		void schoolNameSubstring() {
			Scholarship target = scholarship(1L, "서울시립대 장학금", "가상재단");
			Notice notice = notice(target, condition(target, ConditionType.UNIVERSITY_TYPE,
					ConditionNecessity.REQUIRED, "서울시립대학교 재학생"));
			UserProfile profile = UserProfile.builder().school(EligibilityFixtures.SEOUL_NATIONAL).build();

			// 고친 뒤 기대 결과: 학교 ID 로 대조해 MISMATCH, 최종 INELIGIBLE.
			assertThat(judgeOnly(profile, notice)).isEqualTo(Result.MATCH);
			assertRecommendedAsEligible(profile, notice);
		}
	}

	@Nested
	@DisplayName("온보딩 미완료 사용자를 화면마다 다르게 다룬다")
	class NotOnboarded {

		/** 프로필 행이 없는 회원과, 행은 있지만 온보딩을 끝내지 않은 회원. */
		enum ProfileState { MISSING, INCOMPLETE }

		@ParameterizedTest
		@EnumSource(ProfileState.class)
		@DisplayName("현재: 큐레이팅은 온보딩을 요구하지만 홈 건수와 맞춤 달력에는 공고가 들어간다")
		void homeAndCalendarSkipOnboardingCheck(ProfileState state) {
			Scholarship target = scholarship(1L, "소득 조건 장학금", "가상재단");
			Notice notice = notice(target, requiredIncome(target));
			UserProfile profile = state == ProfileState.MISSING ? null : UserProfile.builder().build();
			RecommendationHarness harness = RecommendationHarness.notOnboarded(profile, notice);

			assertThat(harness.curate().viewMode()).isEqualTo(CuratedViewMode.ONBOARDING_REQUIRED);
			// 고친 뒤 기대 결과: 홈의 신규 맞춤 건수는 0, 맞춤 달력은 비어 있다. 세 화면이 같은 자격 상태를 쓴다.
			assertThat(harness.home().newMatchedCount()).isEqualTo(1);
			assertThat(harness.home().hasNewMatched()).isTrue();
			assertThat(harness.matchedCalendar(notice).events())
					.extracting(event -> event.scholarshipId()).containsExactly(1L);
		}
	}

	@Nested
	@DisplayName("이슈 #226 운영 사례")
	class IssueCases {

		@Test
		@DisplayName("현재: #1873 한국외대 세부 전공 공고를 건국대 공학계열 학생이 충족한다")
		void notice1873() {
			Notice notice = EligibilityFixtures.notice1873();

			// 고친 뒤 기대 결과: 대상 학교·세부 전공이 원문대로 저장되면 MISMATCH, 최종 INELIGIBLE.
			// 세부 전공을 해석하지 못한 상태라면 UNKNOWN, NEEDS_VERIFICATION.
			assertThat(judgeOnly(EligibilityFixtures.issueProfile(), notice)).isEqualTo(Result.MATCH);
			CuratedScholarshipResponse response = assertRecommendedAsEligible(
					EligibilityFixtures.issueProfile(), notice);
			assertThat(response.featured().get(0).matchReasons()).contains("전공 계열 일치");
		}

		@Test
		@DisplayName("현재: #1831 한국외대 소속 조건이 빠진 공고가 건국대 학생에게 추천된다")
		void notice1831() {
			Notice notice = EligibilityFixtures.notice1831();

			assertThat(notice.conditions()).extracting(condition -> condition.getConditionType())
					.doesNotContain(ConditionType.UNIVERSITY_TYPE);
			// 고친 뒤 기대 결과: 대상 학교가 빠진 공고라 공개 단계에서 막힌다. 판정기에 들어오면 NEEDS_VERIFICATION.
			// 원문 근거로 한국외대가 채워지면 INELIGIBLE. 원문에 없는 성적 조건은 제거한다.
			assertRecommendedAsEligible(EligibilityFixtures.issueProfile(), notice);
		}

		@Test
		@DisplayName("현재: #1794 필수 5개 중 성적만 확인된 공고가 지원 가능이다")
		void notice1794() {
			Notice notice = EligibilityFixtures.notice1794();
			RecommendationHarness harness = RecommendationHarness.onboarded(
					EligibilityFixtures.issueProfile(), notice);

			assertThat(harness.judge(notice)).extracting(ConditionJudgement::result).containsExactly(
					Result.MATCH, Result.UNKNOWN, Result.UNKNOWN, Result.UNKNOWN, Result.UNKNOWN);
			// 고친 뒤 기대 결과: NEEDS_VERIFICATION. 상단 추천과 지원 가능 건수에서 빠진다.
			assertRecommendedAsEligible(EligibilityFixtures.issueProfile(), notice);
		}
	}

	private static Result judgeOnly(UserProfile profile, Notice notice) {
		return RecommendationHarness.onboarded(profile, notice).judge(notice).get(0).result();
	}

	/** 공고 한 건이 상단 추천·지원 가능 건수·홈 건수·맞춤 달력에 모두 들어가는 현재 동작. */
	private static CuratedScholarshipResponse assertRecommendedAsEligible(UserProfile profile, Notice notice) {
		RecommendationHarness harness = RecommendationHarness.onboarded(profile, notice);
		CuratedScholarshipResponse response = harness.curate();
		assertThat(response.featured()).extracting(ScholarshipCard::scholarshipId).containsExactly(notice.id());
		assertThat(response.featured().get(0).eligible()).isTrue();
		assertThat(response.featuredCount()).isEqualTo(1);
		assertThat(harness.home().newMatchedCount()).isEqualTo(1);
		assertThat(harness.matchedCalendar(notice).events())
				.extracting(event -> event.scholarshipId()).containsExactly(notice.id());
		return response;
	}
}
