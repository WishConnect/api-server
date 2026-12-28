package com.wishconnect.domain.scholarship.eligibility;

import static com.wishconnect.domain.scholarship.eligibility.EligibilityDecision.Status.ELIGIBLE;
import static com.wishconnect.domain.scholarship.eligibility.EligibilityDecision.Status.INELIGIBLE;
import static com.wishconnect.domain.scholarship.eligibility.EligibilityDecision.Status.NEEDS_VERIFICATION;
import static com.wishconnect.domain.scholarship.eligibility.EligibilityFixtures.BUSAN;
import static com.wishconnect.domain.scholarship.eligibility.EligibilityFixtures.HUFS;
import static com.wishconnect.domain.scholarship.eligibility.EligibilityFixtures.KONKUK;
import static com.wishconnect.domain.scholarship.eligibility.EligibilityFixtures.KYUNGHEE;
import static com.wishconnect.domain.scholarship.eligibility.EligibilityFixtures.SEOUL;
import static com.wishconnect.domain.scholarship.eligibility.EligibilityFixtures.condition;
import static com.wishconnect.domain.scholarship.eligibility.EligibilityFixtures.gpa;
import static com.wishconnect.domain.scholarship.eligibility.EligibilityFixtures.notice;
import static com.wishconnect.domain.scholarship.eligibility.EligibilityFixtures.requiredGpa;
import static com.wishconnect.domain.scholarship.eligibility.EligibilityFixtures.requiredIncome;
import static com.wishconnect.domain.scholarship.eligibility.EligibilityFixtures.scholarship;
import static com.wishconnect.domain.scholarship.eligibility.VerifiedCriteria.extracted;
import static com.wishconnect.domain.scholarship.eligibility.VerifiedCriteria.route;
import static com.wishconnect.domain.scholarship.entity.ConditionNecessity.PREFERRED;
import static com.wishconnect.domain.scholarship.entity.ConditionNecessity.REQUIRED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import com.wishconnect.domain.common.entity.MajorCategory;
import com.wishconnect.domain.common.entity.School;
import com.wishconnect.domain.scholarship.dto.CuratedScholarshipResponse;
import com.wishconnect.domain.scholarship.dto.CuratedScholarshipResponse.ScholarshipCard;
import com.wishconnect.domain.scholarship.dto.CuratedViewMode;
import com.wishconnect.domain.scholarship.dto.ScholarshipDetailResponse;
import com.wishconnect.domain.scholarship.dto.ScholarshipDetailResponse.ConditionCheck;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.AcademicPeriod;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.Condition;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.DataStatus;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.Membership;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.MembershipOperator;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.Target;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.TargetType;
import com.wishconnect.domain.scholarship.eligibility.EligibilityDecision.Status;
import com.wishconnect.domain.scholarship.eligibility.EligibilityDecision.UnknownReason;
import com.wishconnect.domain.scholarship.eligibility.EligibilityFixtures.Notice;
import com.wishconnect.domain.scholarship.entity.ConditionOperator;
import com.wishconnect.domain.scholarship.entity.ConditionRef;
import com.wishconnect.domain.scholarship.entity.ConditionScope;
import com.wishconnect.domain.scholarship.entity.ConditionType;
import com.wishconnect.domain.scholarship.entity.CriterionStatus;
import com.wishconnect.domain.scholarship.entity.Scholarship;
import com.wishconnect.domain.scholarship.entity.ScholarshipCondition;
import com.wishconnect.domain.scholarship.entity.TargetSchoolScope;
import com.wishconnect.domain.user.entity.UserProfile;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * 이슈 #226 회귀 — 자격 판정과 화면.
 *
 * <p>저장 행만 있는 공고는 원문을 검수하지 않은 {@code UNVERIFIED} 라 언제나 확인 필요다.
 * ELIGIBLE·INELIGIBLE 은 {@link VerifiedCriteria} 로 검수가 끝난 상태를 만들어 확인한다.
 * 모든 사례는 {@link #assertEverywhere} 로 목록·건수·홈·달력·상세·알림이 같은 상태인지 함께 본다.
 */
class EligibilityAndViewRegressionTest {

	@Nested
	@DisplayName("확인하지 못한 자격은 확인 필요다")
	class Unverified {

		@Test
		@DisplayName("대상 학교가 빠진 건국대 공고는 경희대 학생에게 지원 가능이 아니다")
		void otherSchoolNoticeWithoutSchool() {
			Notice konkukOnly = notice(scholarship(1L, "건국대학교 재학생 장학금", "건국대학교 총동문회"));

			assertEverywhere(RecommendationHarness.onboarded(student(KYUNGHEE), konkukOnly),
					konkukOnly, NEEDS_VERIFICATION);
		}

		@Test
		@DisplayName("조건이 0개인 공고는 원문에서 제한 없음을 확인했을 때만 지원 가능이다")
		void noConditions() {
			Notice empty = notice(scholarship(1L, "조건 없는 공고", "가상재단"));

			assertEverywhere(RecommendationHarness.onboarded(UserProfile.builder().build(), empty),
					empty, NEEDS_VERIFICATION);
			assertEverywhere(RecommendationHarness.onboarded(UserProfile.builder().build(), empty)
					.verified(empty, VerifiedCriteria.noRestrictions()), empty, ELIGIBLE);
		}

		@Test
		@DisplayName("원문을 검수한 공고라도 필수 조건을 확인할 수 없으면 확인 필요다")
		void everyRequiredConditionUnknown() {
			Notice unknownOnly = notice(scholarship(1L, "소득·추천 필요", "가상재단"));

			ScholarshipDetailResponse detail = assertEverywhere(
					RecommendationHarness.onboarded(UserProfile.builder().build(), unknownOnly)
							.verified(unknownOnly, extracted(VerifiedCriteria.incomeAtMost("income", 8),
									VerifiedCriteria.manual("letter", ConditionType.RECOMMENDATION_REQUIRED))),
					unknownOnly, NEEDS_VERIFICATION);

			assertThat(detail.conditionChecks()).extracting(ConditionCheck::unknownReason)
					.containsExactly(UnknownReason.MISSING_PROFILE, UnknownReason.UNSUPPORTED_CONDITION);
		}

		@Test
		@DisplayName("여러 장학금이 섞인 공고는 전형 정보가 없으면 확인 필요이고 조건을 대조하지 않는다")
		void combinedWithoutRoutes() {
			Notice combined = notice(scholarship(1L, "통합 공고", "가상재단", true));

			ScholarshipDetailResponse detail = assertEverywhere(
					RecommendationHarness.onboarded(student(KYUNGHEE), combined)
							.verified(combined, extracted(VerifiedCriteria.school("s", REQUIRED, KONKUK))),
					combined, NEEDS_VERIFICATION);

			assertThat(detail.conditionChecks()).extracting(ConditionCheck::result).containsOnly("UNKNOWN");
		}
	}

	@Nested
	@DisplayName("대상 학교")
	class TargetSchool {

		@Test
		@DisplayName("건국대 전용 공고는 건국대 학생에게만 나오고 다른 학교 학생에게는 미충족 목록에도 없다")
		void konkukOnly() {
			Notice konkukOnly = notice(scholarship(1L, "건국대학교 재학생 장학금", "건국대학교 총동문회"));
			EligibilityCriteria criteria = extracted(VerifiedCriteria.school("s", REQUIRED, KONKUK));

			assertEverywhere(RecommendationHarness.onboarded(student(KONKUK), konkukOnly)
					.verified(konkukOnly, criteria), konkukOnly, ELIGIBLE);

			RecommendationHarness kyunghee = RecommendationHarness.onboarded(student(KYUNGHEE), konkukOnly)
					.verified(konkukOnly, criteria);
			assertEverywhere(kyunghee, konkukOnly, INELIGIBLE);
			assertThat(kyunghee.curate().ineligibleScholarships()).isEmpty();
		}

		@Test
		@DisplayName("공고를 낸 학교(school_id)가 다르다는 이유만으로 막지 않는다")
		void postingSchoolIsNotTarget() {
			Scholarship posted = scholarship(1L, "전국 대학생 장학금", "건국대학교");
			posted.assignSchool(KONKUK);
			Notice notice = notice(posted);

			assertEverywhere(RecommendationHarness.onboarded(student(KYUNGHEE), notice)
					.verified(notice, VerifiedCriteria.noRestrictions()), notice, ELIGIBLE);
		}

		@Test
		@DisplayName("서울대 학생은 서울시립대 전용 공고를 충족하지 않는다")
		void schoolNameSubstring() {
			Notice notice = notice(scholarship(1L, "서울시립대 장학금", "가상재단"));
			School cityUniversity = School.builder().id(5L).name("서울시립대학교").build();

			assertEverywhere(RecommendationHarness.onboarded(student(EligibilityFixtures.SEOUL_NATIONAL), notice)
					.verified(notice, extracted(VerifiedCriteria.school("s", REQUIRED, cityUniversity))),
					notice, INELIGIBLE);
		}
	}

	@Nested
	@DisplayName("우대 조건만 맞지 않는 공고는 지원 가능이다")
	class PreferredMismatch {

		@Test
		@DisplayName("학교 우대만 불일치")
		void preferredSchool() {
			assertStillEligible(VerifiedCriteria.school("p", PREFERRED, KONKUK));
		}

		@Test
		@DisplayName("지역 우대만 불일치")
		void preferredRegion() {
			assertStillEligible(VerifiedCriteria.residence("p", PREFERRED, SEOUL));
		}

		private void assertStillEligible(Condition preferred) {
			Notice notice = notice(scholarship(1L, "우대 장학금", "가상재단"));
			UserProfile profile = UserProfile.builder().school(KYUNGHEE).region(BUSAN)
					.semesterGpa(gpa("3.80")).build();

			ScholarshipDetailResponse detail = assertEverywhere(RecommendationHarness.onboarded(profile, notice)
					.verified(notice, extracted(VerifiedCriteria.gpa("g", AcademicPeriod.PREVIOUS_SEMESTER, "4.5"),
							preferred)), notice, ELIGIBLE);

			assertThat(detail.conditionChecks()).extracting(ConditionCheck::result)
					.containsExactly("MATCH", "MISMATCH");
		}
	}

	@Nested
	@DisplayName("성적과 학년")
	class GpaAndGrade {

		@ParameterizedTest(name = "직전 {0}, 누적 {1} → {2}")
		@CsvSource({"2.50,4.00,INELIGIBLE", "3.00,2.00,ELIGIBLE"})
		@DisplayName("기준 학기와 만점을 명시한 평점은 그 학기 평점으로만 대조한다")
		void statedPeriodAndScale(String previous, String cumulative, Status expected) {
			Notice notice = notice(scholarship(1L, "직전 학기 성적 장학금", "가상재단"));
			UserProfile profile = UserProfile.builder().semesterGpa(gpa(previous))
					.cumulativeGpa(gpa(cumulative)).build();

			assertEverywhere(RecommendationHarness.onboarded(profile, notice).verified(notice,
					extracted(VerifiedCriteria.gpa("g", AcademicPeriod.PREVIOUS_SEMESTER, "4.5"))), notice, expected);
		}

		@ParameterizedTest(name = "기준 학기 {0}, 만점 {1}")
		@CsvSource({"PREVIOUS_SEMESTER,", ",4.5", ","})
		@DisplayName("공고에 만점이나 기준 학기가 없으면 추정하지 않고 확인 필요로 둔다")
		void missingPeriodOrScale(AcademicPeriod period, String scale) {
			Notice notice = notice(scholarship(1L, "성적 장학금", "가상재단"));
			UserProfile profile = UserProfile.builder().semesterGpa(gpa("4.30")).cumulativeGpa(gpa("4.30")).build();

			assertEverywhere(RecommendationHarness.onboarded(profile, notice).verified(notice,
					extracted(VerifiedCriteria.gpa("g", period, scale))), notice, NEEDS_VERIFICATION);
		}

		@ParameterizedTest(name = "{0} → {1}")
		@CsvSource({"1학년,INELIGIBLE", "2학년,ELIGIBLE", "3학년,ELIGIBLE"})
		@DisplayName("'2학년 이상' 은 3학년도 충족한다")
		void gradeOrAbove(String grade, Status expected) {
			Notice notice = notice(scholarship(1L, "2학년 이상 장학금", "가상재단"));

			assertEverywhere(RecommendationHarness.onboarded(UserProfile.builder().grade(grade).build(), notice)
					.verified(notice, extracted(VerifiedCriteria.gradeAtLeast("y", 2))), notice, expected);
		}

		@ParameterizedTest(name = "저장값 {0} {1}~{2}")
		@CsvSource({"BETWEEN,3,4", "GTE,3,"})
		@DisplayName("검수하지 않은 '2학년 이상' 은 저장 형태와 관계없이 3학년을 탈락시키지 않는다")
		void unverifiedGrade(ConditionOperator operator, Integer value, Integer max) {
			Scholarship target = scholarship(1L, "2학년 이상 장학금", "가상재단");
			Notice notice = notice(target, condition(target, ConditionType.GRADE_LEVEL, REQUIRED, "2학년 이상",
					operator, value, max));

			assertEverywhere(RecommendationHarness.onboarded(UserProfile.builder().grade("3학년").build(), notice),
					notice, NEEDS_VERIFICATION);
		}
	}

	@Nested
	@DisplayName("전형이 여러 개인 공고")
	class Routes {

		private final Notice notice = notice(scholarship(1L, "학교별 전형 장학금", "가상재단"));
		private final EligibilityCriteria criteria = VerifiedCriteria.withRoutes(
				List.of(VerifiedCriteria.incomeAtMost("income", 3)),
				route("A", VerifiedCriteria.school("a", REQUIRED, HUFS)),
				route("B", VerifiedCriteria.school("b", REQUIRED, KONKUK)));

		@Test
		@DisplayName("전형 하나를 충족하면 지원 가능이고 상세에서 어느 전형인지 알 수 있다")
		void oneRouteMatched() {
			ScholarshipDetailResponse detail = assertEverywhere(RecommendationHarness.onboarded(
					UserProfile.builder().school(KONKUK).incomeLevel(2).build(), notice)
					.verified(notice, criteria), notice, ELIGIBLE);

			assertThat(detail.matchedRouteIds()).containsExactly("B");
			assertThat(detail.conditionChecks())
					.extracting(ConditionCheck::routeId, ConditionCheck::routeHeading, ConditionCheck::result)
					.containsExactly(org.assertj.core.groups.Tuple.tuple(null, null, "MATCH"),
							org.assertj.core.groups.Tuple.tuple("A", "전형 A", "MISMATCH"),
							org.assertj.core.groups.Tuple.tuple("B", "전형 B", "MATCH"));
			assertThat(detail.matchReasons()).doesNotContain("다른 학교 대상(건국대학교)");
		}

		@Test
		@DisplayName("모든 전형이 다른 학교 전용이면 미충족 목록에도 올리지 않는다")
		void everyRouteForOtherSchools() {
			RecommendationHarness harness = RecommendationHarness.onboarded(
					UserProfile.builder().school(KYUNGHEE).incomeLevel(2).build(), notice).verified(notice, criteria);

			assertEverywhere(harness, notice, INELIGIBLE);
			assertThat(harness.curate().ineligibleScholarships()).isEmpty();
		}

		@Test
		@DisplayName("학교는 맞고 소득만 넘으면 미충족 목록에 나온다")
		void incomeOnly() {
			RecommendationHarness harness = RecommendationHarness.onboarded(
					UserProfile.builder().school(KONKUK).incomeLevel(9).build(), notice).verified(notice, criteria);

			assertEverywhere(harness, notice, INELIGIBLE);
			assertThat(harness.curate().ineligibleScholarships())
					.extracting(ScholarshipCard::scholarshipId).containsExactly(1L);
		}
	}

	@Nested
	@DisplayName("개인 판정을 하지 않는 사용자")
	class NotPersonalized {

		/** 프로필 행이 없는 회원과, 행은 있지만 온보딩을 끝내지 않은 회원. */
		enum ProfileState { MISSING, INCOMPLETE }

		@ParameterizedTest
		@EnumSource(ProfileState.class)
		@DisplayName("온보딩 미완료면 홈 건수는 0, 맞춤 달력과 알림은 비고, 카드와 상세의 상태는 null 이다")
		void notOnboarded(ProfileState state) {
			Notice notice = notice(scholarship(1L, "제한 없는 장학금", "가상재단"));
			UserProfile profile = state == ProfileState.MISSING ? null : UserProfile.builder().build();
			RecommendationHarness harness = RecommendationHarness.notOnboarded(profile, notice)
					.verified(notice, VerifiedCriteria.noRestrictions());

			CuratedScholarshipResponse curated = harness.curate();
			assertThat(curated.viewMode()).isEqualTo(CuratedViewMode.ONBOARDING_REQUIRED);
			assertThat(curated.needsVerificationScholarships()).isEmpty();
			// 프론트가 미충족 카드로 그리지 않도록 eligible 은 true 를 유지한다.
			assertThat(curated.featured()).singleElement().satisfies(card -> {
				assertThat(card.eligible()).isTrue();
				assertThat(card.eligibilityStatus()).isNull();
			});
			assertThat(harness.home().newMatchedCount()).isZero();
			assertThat(harness.home().urgentDeadlineCount()).isZero();
			assertThat(harness.home().hasNewMatched()).isFalse();
			assertThat(harness.matchedCalendar(notice).events()).isEmpty();
			assertThat(harness.notificationTargets(20)).isEmpty();
			assertThat(harness.detail(notice).eligibilityStatus()).isNull();
			assertThat(harness.detail(notice).matchReasons()).isEmpty();
		}

		@Test
		@DisplayName("비로그인 상세는 조건을 보여주되 모두 판정 불가다")
		void guestDetail() {
			Scholarship target = scholarship(1L, "소득 장학금", "가상재단");
			Notice notice = notice(target, requiredIncome(target));

			ScholarshipDetailResponse detail = RecommendationHarness.notOnboarded(null, notice).guestDetail(notice);

			assertThat(detail.eligibilityStatus()).isNull();
			assertThat(detail.conditionChecks()).singleElement().satisfies(check -> {
				assertThat(check.requirement()).isEqualTo("소득 8분위 이하");
				assertThat(check.result()).isEqualTo("UNKNOWN");
				assertThat(check.unknownReason()).isEqualTo(UnknownReason.MISSING_PROFILE);
			});
		}
	}

	@Nested
	@DisplayName("이슈 #226 운영 사례")
	class IssueCases {

		@Test
		@DisplayName("#1873 한국외대 세부 전공 공고는 건국대 공학계열 학생에게 지원 가능이 아니다")
		void notice1873() {
			Notice notice = EligibilityFixtures.notice1873();
			UserProfile profile = EligibilityFixtures.issueProfile();

			assertEverywhere(RecommendationHarness.onboarded(profile, notice), notice, NEEDS_VERIFICATION);

			Condition unresolvedMajor = VerifiedCriteria.condition("m", ConditionType.MAJOR_FIELD, REQUIRED,
					new Membership(MembershipOperator.INCLUDED,
							List.of(new Target(TargetType.MAJOR, null, "TESOL영어학"))), "TESOL영어학 전공자");
			assertEverywhere(RecommendationHarness.onboarded(profile, notice)
					.verified(notice, extracted(unresolvedMajor)), notice, NEEDS_VERIFICATION);
			assertEverywhere(RecommendationHarness.onboarded(profile, notice).verified(notice,
					extracted(VerifiedCriteria.school("s", REQUIRED, HUFS), unresolvedMajor)), notice, INELIGIBLE);
		}

		@Test
		@DisplayName("#1831 한국외대 소속 조건이 빠진 공고는 확인 필요, 채워지면 미충족이다")
		void notice1831() {
			Notice notice = EligibilityFixtures.notice1831();
			UserProfile profile = EligibilityFixtures.issueProfile();

			assertEverywhere(RecommendationHarness.onboarded(profile, notice), notice, NEEDS_VERIFICATION);
			assertEverywhere(RecommendationHarness.onboarded(profile, notice).verified(notice,
					extracted(VerifiedCriteria.school("s", REQUIRED, HUFS))), notice, INELIGIBLE);
		}

		@Test
		@DisplayName("#1794 필수 5개 중 성적만 확인된 공고는 확인 필요다")
		void notice1794() {
			Notice notice = EligibilityFixtures.notice1794();

			assertEverywhere(RecommendationHarness.onboarded(EligibilityFixtures.issueProfile(), notice),
					notice, NEEDS_VERIFICATION);
		}
	}

	/** 저장한 조건을 실제 변환기로 옮겨 판정까지 본다. */
	@Nested
	@DisplayName("검수를 끝낸 통합 공고")
	class CombinedNotice {

		private final Scholarship combined = scholarship(1L, "교외통합장학금", "가상재단", true);

		private ScholarshipCondition major(int number, String name, MajorCategory category) {
			ScholarshipCondition row = condition(combined, ConditionType.MAJOR_FIELD, REQUIRED, category + " 전공",
					ConditionOperator.EQ, null, null, ConditionRef.ofCode(category.name()));
			row.changeCriterionStatus(CriterionStatus.STRUCTURED);
			row.applyRoute(ConditionScope.ROUTE, number, name);
			return row;
		}

		private ScholarshipCondition income(int number, String name) {
			ScholarshipCondition row = requiredIncome(combined);
			row.applyNumeric(CriterionStatus.STRUCTURED, EligibilityCriteria.Metric.INCOME_BRACKET,
					ConditionOperator.LTE, 8, null, null, null);
			row.applyRoute(ConditionScope.ROUTE, number, name);
			return row;
		}

		private ScholarshipDetailResponse assess(DataStatus status, Status expected, ScholarshipCondition... rows) {
			combined.changeTargetSchools(TargetSchoolScope.SPECIFIC, List.of(KONKUK), "건국대학교 재학생");
			combined.changeEligibilityDataStatus(status, null);
			Notice notice = notice(combined, rows);
			return assertEverywhere(RecommendationHarness.onboarded(EligibilityFixtures.issueProfile(), notice)
					.verified(notice, new StoredEligibilityCriteriaAssembler().assemble(combined, notice.conditions())),
					notice, expected);
		}

		@Test
		@DisplayName("전형 A 불충족, 전형 B 충족이면 지원 가능하고 충족한 전형은 B 다")
		void oneRouteMatches() {
			ScholarshipDetailResponse detail = assess(DataStatus.EXTRACTED, ELIGIBLE,
					major(1, "가온장학", MajorCategory.HUMANITIES_SOCIAL), major(2, "누리장학", MajorCategory.ENGINEERING));

			assertThat(detail.matchedRouteIds()).containsExactly("route-2");
			assertThat(detail.conditionChecks())
					.extracting(ConditionCheck::routeId, ConditionCheck::routeHeading, ConditionCheck::result)
					.containsExactly(tuple(null, null, "MATCH"), tuple("route-1", "가온장학", "MISMATCH"),
							tuple("route-2", "누리장학", "MATCH"));
		}

		@Test
		@DisplayName("모든 전형이 불충족이면 지원 불가다")
		void noRouteMatches() {
			assertThat(assess(DataStatus.EXTRACTED, INELIGIBLE, major(1, "가온장학", MajorCategory.HUMANITIES_SOCIAL),
					major(2, "누리장학", MajorCategory.HUMANITIES_SOCIAL)).matchedRouteIds()).isEmpty();
		}

		@Test
		@DisplayName("불충족이 아닌 전형 가운데 판정할 수 없는 것이 있으면 확인 필요다")
		void someRouteUnknown() {
			assertThat(assess(DataStatus.EXTRACTED, NEEDS_VERIFICATION, major(1, "가온장학", MajorCategory.HUMANITIES_SOCIAL),
					income(2, "누리장학")).matchedRouteIds()).isEmpty();
		}

		@Test
		@DisplayName("전형을 나눠 두었어도 관리자가 검수하기 전에는 확인 필요이고 전형을 보여주지 않는다")
		void beforeReview() {
			ScholarshipDetailResponse detail = assess(DataStatus.REVIEW_REQUIRED, NEEDS_VERIFICATION,
					major(1, "가온장학", MajorCategory.HUMANITIES_SOCIAL), major(2, "누리장학", MajorCategory.ENGINEERING));

			assertThat(detail.matchedRouteIds()).isEmpty();
			assertThat(detail.conditionChecks()).allSatisfy(check -> {
				assertThat(check.result()).isEqualTo("UNKNOWN");
				assertThat(check.routeId()).isNull();
			});
		}
	}

	@Test
	@DisplayName("추천 알림은 상단 5건을 빼지 않고 지원 가능한 공고를 순위대로 최대 건수만큼 고른다")
	void notificationsFollowRanking() {
		Notice[] notices = new Notice[8];
		for (int i = 0; i < notices.length; i++) {
			Scholarship target = scholarship(i + 1L, "장학금" + i, "가상재단" + i);
			notices[i] = notice(target, requiredGpa(target, "평점 3.0 이상"));
		}
		RecommendationHarness harness = RecommendationHarness.onboarded(student(KONKUK), notices);
		for (int i = 0; i < notices.length - 1; i++) {
			harness.verified(notices[i], VerifiedCriteria.noRestrictions());
		}

		List<Long> featured = harness.curate().featured().stream().map(ScholarshipCard::scholarshipId).toList();

		assertThat(featured).hasSize(7);
		assertThat(harness.notificationTargets(20)).isEqualTo(featured);
		assertThat(harness.notificationTargets(3)).isEqualTo(featured.subList(0, 3));
	}

	@Test
	@DisplayName("공고가 여러 건이어도 조건은 한 번에 읽는다")
	void loadsConditionsOnce() {
		RecommendationHarness harness = RecommendationHarness.onboarded(student(KONKUK),
				EligibilityFixtures.notice1794(), EligibilityFixtures.notice1831(), EligibilityFixtures.notice1873());

		harness.curate();

		harness.verifyConditionsLoadedOnce();
	}

	private static UserProfile student(School school) {
		return UserProfile.builder().school(school).build();
	}

	/** 공고 한 건의 상태가 목록·건수·홈·맞춤 달력·상세·알림에서 모두 같은지 본다. */
	private static ScholarshipDetailResponse assertEverywhere(RecommendationHarness harness, Notice notice,
			Status expected) {
		CuratedScholarshipResponse curated = harness.curate();
		List<Long> whenEligible = expected == ELIGIBLE ? List.of(notice.id()) : List.of();

		assertThat(curated.featured()).extracting(ScholarshipCard::scholarshipId).isEqualTo(whenEligible);
		assertThat(curated.featuredCount()).isEqualTo(whenEligible.size());
		assertThat(curated.needsVerificationScholarships()).extracting(ScholarshipCard::scholarshipId)
				.isEqualTo(expected == NEEDS_VERIFICATION ? List.of(notice.id()) : List.of());
		if (expected != ELIGIBLE) {
			assertThat(curated.campusScholarships()).isEmpty();
			assertThat(curated.otherScholarships()).isEmpty();
		}
		for (List<ScholarshipCard> section : List.of(curated.featured(), curated.campusScholarships(),
				curated.otherScholarships(), curated.needsVerificationScholarships(),
				curated.ineligibleScholarships())) {
			assertThat(section).allSatisfy(card -> {
				assertThat(card.eligibilityStatus()).isEqualTo(expected);
				assertThat(card.eligible()).isEqualTo(expected == ELIGIBLE);
			});
		}
		assertThat(harness.home().newMatchedCount()).isEqualTo(whenEligible.size());
		assertThat(harness.matchedCalendar(notice).events())
				.extracting(event -> event.scholarshipId()).isEqualTo(whenEligible);
		assertThat(harness.notificationTargets(20)).isEqualTo(whenEligible);
		ScholarshipDetailResponse detail = harness.detail(notice);
		assertThat(detail.eligibilityStatus()).isEqualTo(expected);
		return detail;
	}
}
