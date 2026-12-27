package com.wishconnect.domain.scholarship.eligibility;

import static com.wishconnect.domain.scholarship.eligibility.ConditionJudgeFixtures.MATCH;
import static com.wishconnect.domain.scholarship.eligibility.ConditionJudgeFixtures.MISMATCH;
import static com.wishconnect.domain.scholarship.eligibility.ConditionJudgeFixtures.MISSING_PROFILE;
import static com.wishconnect.domain.scholarship.eligibility.ConditionJudgeFixtures.SOURCE_UNVERIFIED;
import static com.wishconnect.domain.scholarship.eligibility.ConditionJudgeFixtures.UNSUPPORTED;
import static com.wishconnect.domain.scholarship.eligibility.ConditionJudgeFixtures.condition;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.wishconnect.domain.common.entity.Major;
import com.wishconnect.domain.common.entity.MajorCategory;
import com.wishconnect.domain.common.entity.Region;
import com.wishconnect.domain.common.entity.School;
import com.wishconnect.domain.common.repository.MajorRepository;
import com.wishconnect.domain.common.repository.RegionRepository;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.Membership;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.MembershipOperator;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.Target;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.TargetType;
import com.wishconnect.domain.scholarship.eligibility.EligibilityDecision.ConditionJudgement;
import com.wishconnect.domain.scholarship.util.MatchProfile;
import com.wishconnect.domain.user.entity.EnrollmentStatus;
import com.wishconnect.domain.user.entity.UserProfile;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

@DisplayName("대상 조건 판정")
class MembershipConditionJudgeTest {

	private final MajorRepository majors = mock(MajorRepository.class);
	private final RegionRepository regions = mock(RegionRepository.class);
	private final ConditionJudge judge = ConditionJudgeFixtures.judge(majors, regions);

	@Nested
	@DisplayName("학교")
	class SchoolTarget {

		@Test
		@DisplayName("ID가 같으면 공고의 표기와 관계없이 충족이다")
		void matchesById() {
			assertThat(included(school(3, "한국외대"), at(3, "한국외국어대학교"))).isEqualTo(MATCH);
		}

		@ParameterizedTest(name = "{0} 조건에 {1} 학생")
		@CsvSource({
				"서울대, 서울시립대학교", "서울대학교, 서울여자대학교", "서울대, 서울여대",
				"건국대학교, 경희대학교", "한국외대, 건국대학교"})
		void similarNamesAreDifferentSchools(String label, String mine) {
			assertThat(included(school(1, label), at(2, mine))).isEqualTo(MISMATCH);
		}

		@ParameterizedTest(name = "{0} 조건에 {1} 로 직접 입력한 학생")
		@CsvSource({"건국대, 건국대학교", "건국대학교, 건국 대학교", "건국대학교, 건국대", "건국대학교, 건국대학교"})
		void spellingVariantIsNotConfirmed(String label, String mine) {
			assertThat(included(school(1, label), at(900, mine))).isEqualTo(SOURCE_UNVERIFIED);
		}

		@Test
		void missingInputs() {
			assertThat(included(school(1, "건국대"), UserProfile.builder().build())).isEqualTo(MISSING_PROFILE);
			assertThat(included(school(1, null), at(2, "경희대학교"))).isEqualTo(SOURCE_UNVERIFIED);
			assertThat(included(new Target(TargetType.SCHOOL, null, "건국대"), at(1, "건국대학교")))
					.isEqualTo(SOURCE_UNVERIFIED);
		}

		private Target school(long id, String label) {
			return new Target(TargetType.SCHOOL, String.valueOf(id), label);
		}

		private UserProfile at(long id, String name) {
			return UserProfile.builder().school(School.builder().id(id).name(name).build()).build();
		}
	}

	@Nested
	@DisplayName("전공")
	class MajorTarget {

		private final Target computerScience = new Target(TargetType.MAJOR, "10", "컴퓨터공학과");

		@Test
		void matchesById() {
			assertThat(included(computerScience, studying(10, MajorCategory.ENGINEERING))).isEqualTo(MATCH);
		}

		@Test
		@DisplayName("계열만 같은 다른 학과는 충족도 불충족도 아니다")
		void sameCategoryIsNotMatch() {
			masterMajor(MajorCategory.ENGINEERING);
			assertThat(included(computerScience, studying(11, MajorCategory.ENGINEERING)))
					.isEqualTo(SOURCE_UNVERIFIED);
		}

		@Test
		void differentCategoryIsMismatch() {
			masterMajor(MajorCategory.ENGINEERING);
			assertThat(included(computerScience, studying(11, MajorCategory.HUMANITIES_SOCIAL))).isEqualTo(MISMATCH);
		}

		@Test
		@DisplayName("어느 한쪽 계열이라도 모르면 불일치로 확정하지 않는다")
		void unknownCategory() {
			assertThat(included(computerScience, studying(11, null))).isEqualTo(MISSING_PROFILE);
			assertThat(included(computerScience, studying(11, MajorCategory.ENGINEERING)))
					.isEqualTo(SOURCE_UNVERIFIED);
			masterMajor(null);
			assertThat(included(computerScience, studying(11, MajorCategory.ENGINEERING)))
					.isEqualTo(SOURCE_UNVERIFIED);
		}

		@Test
		void missingMajor() {
			assertThat(included(computerScience, UserProfile.builder().build())).isEqualTo(MISSING_PROFILE);
		}

		@Test
		@DisplayName("계열 조건은 계열 코드로 판정한다")
		void category() {
			Target engineering = new Target(TargetType.MAJOR_CATEGORY, "ENGINEERING", "공학계열");
			assertThat(included(engineering, studying(11, MajorCategory.ENGINEERING))).isEqualTo(MATCH);
			assertThat(included(engineering, studying(11, MajorCategory.MEDICAL))).isEqualTo(MISMATCH);
			assertThat(included(engineering, studying(11, null))).isEqualTo(MISSING_PROFILE);
			assertThat(included(new Target(TargetType.MAJOR_CATEGORY, "공학계열", "공학계열"),
					studying(11, MajorCategory.ENGINEERING))).isEqualTo(SOURCE_UNVERIFIED);
		}

		@Test
		@DisplayName("단과대학은 프로필에 없어 학과로 추정하지 않는다")
		void faculty() {
			assertThat(included(new Target(TargetType.FACULTY, "10", "공과대학"),
					studying(10, MajorCategory.ENGINEERING))).isEqualTo(MISSING_PROFILE);
		}

		@Test
		@DisplayName("같은 전공의 계열은 한 번만 조회한다")
		void cachesCategory() {
			masterMajor(MajorCategory.ENGINEERING);
			included(computerScience, studying(11, MajorCategory.MEDICAL));
			included(computerScience, studying(12, MajorCategory.MEDICAL));
			verify(majors, times(1)).findById(10L);
		}

		private void masterMajor(MajorCategory category) {
			when(majors.findById(10L)).thenReturn(
					Optional.of(Major.builder().id(10L).name("컴퓨터공학과").category(category).build()));
		}

		private UserProfile studying(long id, MajorCategory category) {
			return UserProfile.builder()
					.major(Major.builder().id(id).name("내 전공").category(category).build()).build();
		}
	}

	@Nested
	@DisplayName("지역")
	class RegionTarget {

		private final Region daegu = Region.builder().id(1L).name("대구").build();
		private final Region daeguSeogu = Region.builder().id(2L).name("서구").parent(daegu).build();
		private final Region busan = Region.builder().id(3L).name("부산").build();

		@Test
		void comparesWithParentRegion() {
			when(regions.findById(3L)).thenReturn(Optional.of(busan));
			assertThat(included(region(2), living(daeguSeogu))).isEqualTo(MATCH);
			assertThat(included(region(1), living(daeguSeogu))).isEqualTo(MATCH);
			assertThat(included(region(3), living(daeguSeogu))).isEqualTo(MISMATCH);
		}

		@Test
		@DisplayName("시도만 입력한 사용자는 그 안의 시군구 조건을 확인할 수 없다")
		void sidoOnlyProfile() {
			when(regions.findById(2L)).thenReturn(Optional.of(daeguSeogu));
			assertThat(included(region(2), living(daegu))).isEqualTo(MISSING_PROFILE);
			assertThat(included(region(2), living(busan))).isEqualTo(MISMATCH);
		}

		@Test
		void missingInputs() {
			assertThat(included(region(1), UserProfile.builder().build())).isEqualTo(MISSING_PROFILE);
			assertThat(included(region(99), living(busan))).isEqualTo(SOURCE_UNVERIFIED);
		}

		private Target region(long id) {
			return new Target(TargetType.REGION, String.valueOf(id), null);
		}

		private UserProfile living(Region region) {
			return UserProfile.builder().region(region).build();
		}
	}

	@Nested
	@DisplayName("여러 대상과 제외")
	class Combination {

		private final Target enrolled = status("ENROLLED");
		private final Target onLeave = status("ON_LEAVE");
		private final Target graduated = status("GRADUATED");
		private final Target unresolved = new Target(TargetType.ENROLLMENT_STATUS, null, "수료생");
		private final UserProfile student = UserProfile.builder().enrollmentStatus(EnrollmentStatus.ENROLLED).build();

		@Test
		@DisplayName("하나라도 일치하면 해석하지 못한 대상이 있어도 충족이다")
		void includedNeedsOneMatch() {
			assertThat(included(List.of(onLeave, enrolled), student)).isEqualTo(MATCH);
			assertThat(included(List.of(unresolved, enrolled), student)).isEqualTo(MATCH);
			assertThat(included(List.of(onLeave, graduated), student)).isEqualTo(MISMATCH);
			assertThat(included(List.of(onLeave, unresolved), student)).isEqualTo(SOURCE_UNVERIFIED);
		}

		@Test
		@DisplayName("제외 조건은 확인된 일치만 불충족이다")
		void excludedRejectsOnlyConfirmedMatch() {
			assertThat(excluded(List.of(unresolved, enrolled), student)).isEqualTo(MISMATCH);
			assertThat(excluded(List.of(onLeave), student)).isEqualTo(MATCH);
			assertThat(excluded(List.of(onLeave, unresolved), student)).isEqualTo(SOURCE_UNVERIFIED);
			assertThat(excluded(List.of(onLeave), UserProfile.builder().build())).isEqualTo(MISSING_PROFILE);
		}

		@Test
		@DisplayName("사유가 섞이면 공고 쪽 문제를 먼저 알린다")
		void sourceReasonComesFirst() {
			assertThat(included(List.of(enrolled, unresolved), UserProfile.builder().build()))
					.isEqualTo(SOURCE_UNVERIFIED);
		}

		@Test
		void incompleteCriterion() {
			assertThat(included(List.of(), student)).isEqualTo(SOURCE_UNVERIFIED);
			assertThat(excluded(List.of(), student)).isEqualTo(SOURCE_UNVERIFIED);
			assertThat(judge.judge(condition(new Membership(null, List.of(enrolled))), MatchProfile.of(student)))
					.isEqualTo(SOURCE_UNVERIFIED);
			assertThat(included(status("수료"), student)).isEqualTo(SOURCE_UNVERIFIED);
			assertThat(included(new Target(null, "1", "대상"), student)).isEqualTo(SOURCE_UNVERIFIED);
		}

		private Target status(String key) {
			return new Target(TargetType.ENROLLMENT_STATUS, key, null);
		}
	}

	@Test
	@DisplayName("가정형태는 고른 항목만 충족으로 보고, 고르지 않은 항목을 해당 없음으로 단정하지 않는다")
	void familyType() {
		MatchProfile selected = new MatchProfile(UserProfile.builder().build(),
				Set.of(), Set.of(5L), Set.of(), null, null);
		assertThat(judge.judge(condition(membership(TargetType.FAMILY_TYPE, "5")), selected)).isEqualTo(MATCH);
		assertThat(judge.judge(condition(membership(TargetType.FAMILY_TYPE, "6")), selected))
				.isEqualTo(MISSING_PROFILE);
	}

	@Test
	void financialAidType() {
		MatchProfile interested = new MatchProfile(UserProfile.builder().build(),
				Set.of(), Set.of(), Set.of(5L), null, null);
		assertThat(judge.judge(condition(membership(TargetType.FINANCIAL_AID_TYPE, "5")), interested))
				.isEqualTo(MATCH);
		assertThat(judge.judge(condition(membership(TargetType.FINANCIAL_AID_TYPE, "6")), interested))
				.isEqualTo(MISMATCH);
		assertThat(included(new Target(TargetType.FINANCIAL_AID_TYPE, "5", null), UserProfile.builder().build()))
				.isEqualTo(MISSING_PROFILE);
	}

	@ParameterizedTest
	@ValueSource(strings = {"서울", "1.5", " ", "99999999999999999999"})
	@DisplayName("ID가 아닌 키는 확인되지 않은 대상이다")
	void invalidKey(String key) {
		assertThat(included(new Target(TargetType.SCHOOL, key, "건국대"), UserProfile.builder().build()))
				.isEqualTo(SOURCE_UNVERIFIED);
	}

	@Test
	@DisplayName("조회 중 예외가 나도 추천을 멈추지 않는다")
	void convertsExceptionToUnknown() {
		when(majors.findById(anyLong())).thenThrow(new IllegalStateException("조회 실패"));
		UserProfile profile = UserProfile.builder()
				.major(Major.builder().id(1L).name("내 전공").category(MajorCategory.MEDICAL).build()).build();
		assertThat(included(new Target(TargetType.MAJOR, "2", "간호학과"), profile)).isEqualTo(UNSUPPORTED);
	}

	private static Membership membership(TargetType type, String key) {
		return new Membership(MembershipOperator.INCLUDED, List.of(new Target(type, key, null)));
	}

	private ConditionJudgement included(Target target, UserProfile profile) {
		return included(List.of(target), profile);
	}

	private ConditionJudgement included(List<Target> targets, UserProfile profile) {
		return judge.judge(condition(new Membership(MembershipOperator.INCLUDED, targets)), MatchProfile.of(profile));
	}

	private ConditionJudgement excluded(List<Target> targets, UserProfile profile) {
		return judge.judge(condition(new Membership(MembershipOperator.EXCLUDED, targets)), MatchProfile.of(profile));
	}
}
