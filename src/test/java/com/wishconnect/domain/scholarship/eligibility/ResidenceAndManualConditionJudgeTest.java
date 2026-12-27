package com.wishconnect.domain.scholarship.eligibility;

import static com.wishconnect.domain.scholarship.eligibility.ConditionJudgeFixtures.CONDITION_ID;
import static com.wishconnect.domain.scholarship.eligibility.ConditionJudgeFixtures.MATCH;
import static com.wishconnect.domain.scholarship.eligibility.ConditionJudgeFixtures.MISMATCH;
import static com.wishconnect.domain.scholarship.eligibility.ConditionJudgeFixtures.MISSING_PROFILE;
import static com.wishconnect.domain.scholarship.eligibility.ConditionJudgeFixtures.SOURCE_UNVERIFIED;
import static com.wishconnect.domain.scholarship.eligibility.ConditionJudgeFixtures.UNSUPPORTED;
import static com.wishconnect.domain.scholarship.eligibility.ConditionJudgeFixtures.condition;
import static com.wishconnect.domain.scholarship.eligibility.EligibilityFixtures.BUSAN;
import static com.wishconnect.domain.scholarship.eligibility.EligibilityFixtures.HUFS;
import static com.wishconnect.domain.scholarship.eligibility.EligibilityFixtures.KONKUK;
import static com.wishconnect.domain.scholarship.eligibility.EligibilityFixtures.SEOUL;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.wishconnect.domain.common.entity.Region;
import com.wishconnect.domain.common.entity.School;
import com.wishconnect.domain.common.repository.MajorRepository;
import com.wishconnect.domain.common.repository.RegionRepository;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.AcademicPeriod;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.Comparison;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.Condition;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.Criterion;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.Manual;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.ManualReason;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.Membership;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.MembershipOperator;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.Metric;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.Numeric;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.Operator;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.Residence;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.ResidenceBasis;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.ResidenceSubject;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.Target;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.TargetType;
import com.wishconnect.domain.scholarship.eligibility.EligibilityDecision.ConditionJudgement;
import com.wishconnect.domain.scholarship.entity.ConditionNecessity;
import com.wishconnect.domain.scholarship.entity.ConditionType;
import com.wishconnect.domain.scholarship.util.MatchProfile;
import com.wishconnect.domain.user.entity.UserProfile;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

@DisplayName("거주 조건과 자동 판정 불가 조건, 계약 문서 예시")
class ResidenceAndManualConditionJudgeTest {

	private static final Target IN_SEOUL = new Target(TargetType.REGION, SEOUL.getId().toString(), "서울");
	private static final Target UNRESOLVED = new Target(TargetType.REGION, null, "관내");

	private final RegionRepository regions = mock(RegionRepository.class);
	private final ConditionJudge judge = ConditionJudgeFixtures.judge(mock(MajorRepository.class), regions);

	@BeforeEach
	void setUp() {
		when(regions.findById(SEOUL.getId())).thenReturn(Optional.of(SEOUL));
	}

	@Nested
	@DisplayName("거주")
	class ResidenceCondition {

		@Test
		void currentResidence() {
			Residence current = applicant(null, null, IN_SEOUL);
			assertThat(judgeOne(current, living(SEOUL))).isEqualTo(MATCH);
			assertThat(judgeOne(current, living(BUSAN))).isEqualTo(MISMATCH);
			assertThat(judgeOne(current, living(null))).isEqualTo(MISSING_PROFILE);
		}

		@Test
		@DisplayName("거주 기간 조건은 현재 주소만으로 충족 처리하지 않는다")
		void durationIsNotProvenByCurrentAddress() {
			assertThat(judgeOne(applicant(12, null, IN_SEOUL), living(SEOUL))).isEqualTo(MISSING_PROFILE);
			assertThat(judgeOne(applicant(null, LocalDate.of(2025, 1, 1), IN_SEOUL), living(SEOUL)))
					.isEqualTo(MISSING_PROFILE);
		}

		@Test
		@DisplayName("지금 그 지역에 살지 않으면 연속 거주도 불충족이다")
		void durationFailsWhenLivingElsewhere() {
			assertThat(judgeOne(applicant(12, null, IN_SEOUL), living(BUSAN))).isEqualTo(MISMATCH);
		}

		@ParameterizedTest(name = "{0} / {1}")
		@CsvSource({
				"GUARDIAN, RESIDENCE", "GUARDIAN, REGISTERED_ADDRESS", "GUARDIAN, ORIGIN",
				"APPLICANT, REGISTERED_ADDRESS", "APPLICANT, ORIGIN"})
		@DisplayName("보호자 주소, 주민등록지, 출신지를 본인의 거주지역으로 대신하지 않는다")
		void doesNotSubstituteCurrentResidence(ResidenceSubject subject, ResidenceBasis basis) {
			Residence residence = new Residence(subject, basis, List.of(IN_SEOUL), null, null);
			assertThat(judgeOne(residence, living(SEOUL))).isEqualTo(MISSING_PROFILE);
			assertThat(judgeOne(residence, living(BUSAN))).isEqualTo(MISSING_PROFILE);
		}

		@Test
		@DisplayName("지역 중 하나에 살면 충족이고, 해석하지 못한 지역이 남으면 불충족으로 확정하지 않는다")
		void regionList() {
			assertThat(judgeOne(applicant(null, null, UNRESOLVED, IN_SEOUL), living(SEOUL))).isEqualTo(MATCH);
			assertThat(judgeOne(applicant(null, null, UNRESOLVED, IN_SEOUL), living(BUSAN)))
					.isEqualTo(SOURCE_UNVERIFIED);
		}

		@Test
		void incompleteCriterion() {
			assertThat(judgeOne(applicant(null, null), living(SEOUL))).isEqualTo(SOURCE_UNVERIFIED);
			assertThat(judgeOne(applicant(0, null, IN_SEOUL), living(SEOUL))).isEqualTo(SOURCE_UNVERIFIED);
			assertThat(judgeOne(new Residence(null, ResidenceBasis.RESIDENCE, List.of(IN_SEOUL), null, null),
					living(SEOUL))).isEqualTo(SOURCE_UNVERIFIED);
			assertThat(judgeOne(new Residence(ResidenceSubject.APPLICANT, null, List.of(IN_SEOUL), null, null),
					living(SEOUL))).isEqualTo(SOURCE_UNVERIFIED);
		}

		private Residence applicant(Integer minMonths, LocalDate since, Target... targets) {
			return new Residence(ResidenceSubject.APPLICANT, ResidenceBasis.RESIDENCE,
					List.of(targets), minMonths, since);
		}
	}

	@Test
	@DisplayName("자동 판정 불가 조건은 저장된 사유를 그대로 전달한다")
	void manual() {
		UserProfile profile = living(SEOUL);
		assertThat(judgeOne(new Manual(ManualReason.UNSUPPORTED_CONDITION), profile)).isEqualTo(UNSUPPORTED);
		assertThat(judgeOne(new Manual(ManualReason.SOURCE_UNVERIFIED), profile)).isEqualTo(SOURCE_UNVERIFIED);
		assertThat(judgeOne(new Manual(null), profile)).isEqualTo(SOURCE_UNVERIFIED);
		assertThat(judgeOne(null, profile)).isEqualTo(SOURCE_UNVERIFIED);
	}

	@Nested
	@DisplayName("계약 문서의 공통 검증 예시")
	class ContractExamples {

		private final Numeric gpa = academic(Metric.GPA, "3.0", new BigDecimal("4.5"));

		@Test
		@DisplayName("평점 충족, 이수학점 미입력")
		void gpaMetAndCreditsMissing() {
			UserProfile profile = UserProfile.builder().semesterGpa(new BigDecimal("3.50")).build();
			assertThat(judgeOne(gpa, profile)).isEqualTo(MATCH);
			assertThat(judgeOne(academic(Metric.EARNED_CREDITS, "12", null), profile)).isEqualTo(MISSING_PROFILE);
		}

		@Test
		@DisplayName("전형 둘 중 하나 충족")
		void oneOfTwoRoutes() {
			UserProfile profile = UserProfile.builder().school(KONKUK).incomeLevel(2).build();
			assertThat(judgeOne(new Numeric(Metric.INCOME_BRACKET,
					new Comparison(Operator.LTE, BigDecimal.valueOf(3), null), null, null), profile)).isEqualTo(MATCH);
			assertThat(judgeOne(school(HUFS, "한국외대"), profile)).isEqualTo(MISMATCH);
			assertThat(judgeOne(school(KONKUK, "건국대"), profile)).isEqualTo(MATCH);
		}

		/** 문서의 예시는 주민등록지를 아는 경우다. 현재 프로필에는 없으므로 확인할 수 없음이 된다. */
		@Test
		@DisplayName("우대 지역은 주민등록지가 프로필에 없어 확인할 수 없고, 우대 여부가 판정을 바꾸지 않는다")
		void preferredRegisteredAddress() {
			UserProfile profile = UserProfile.builder().semesterGpa(new BigDecimal("3.50")).region(BUSAN).build();
			Condition preferred = new Condition(CONDITION_ID, ConditionType.REGION_RESIDENCY,
					ConditionNecessity.PREFERRED, new Residence(ResidenceSubject.APPLICANT,
							ResidenceBasis.REGISTERED_ADDRESS, List.of(IN_SEOUL), null, null), null);
			assertThat(judgeOne(gpa, profile)).isEqualTo(MATCH);
			assertThat(judge.judge(preferred, MatchProfile.of(profile))).isEqualTo(MISSING_PROFILE);
		}

		private Numeric academic(Metric metric, String value, BigDecimal scale) {
			return new Numeric(metric, new Comparison(Operator.GTE, new BigDecimal(value), null),
					AcademicPeriod.PREVIOUS_SEMESTER, scale);
		}

		private Membership school(School school, String label) {
			return new Membership(MembershipOperator.INCLUDED,
					List.of(new Target(TargetType.SCHOOL, school.getId().toString(), label)));
		}
	}

	private ConditionJudgement judgeOne(Criterion criterion, UserProfile profile) {
		return judge.judge(condition(criterion), MatchProfile.of(profile));
	}

	private static UserProfile living(Region region) {
		return UserProfile.builder().region(region).build();
	}
}
