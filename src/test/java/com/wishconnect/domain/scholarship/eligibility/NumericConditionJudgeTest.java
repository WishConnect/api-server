package com.wishconnect.domain.scholarship.eligibility;

import static com.wishconnect.domain.scholarship.eligibility.ConditionJudgeFixtures.MATCH;
import static com.wishconnect.domain.scholarship.eligibility.ConditionJudgeFixtures.MISMATCH;
import static com.wishconnect.domain.scholarship.eligibility.ConditionJudgeFixtures.MISSING_PROFILE;
import static com.wishconnect.domain.scholarship.eligibility.ConditionJudgeFixtures.SOURCE_UNVERIFIED;
import static com.wishconnect.domain.scholarship.eligibility.ConditionJudgeFixtures.UNSUPPORTED;
import static com.wishconnect.domain.scholarship.eligibility.ConditionJudgeFixtures.condition;
import static org.assertj.core.api.Assertions.assertThat;

import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.AcademicPeriod;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.Comparison;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.Metric;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.Numeric;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.Operator;
import com.wishconnect.domain.scholarship.eligibility.EligibilityDecision.ConditionJudgement;
import com.wishconnect.domain.scholarship.eligibility.EligibilityDecision.Result;
import com.wishconnect.domain.scholarship.util.MatchProfile;
import com.wishconnect.domain.user.entity.UserProfile;
import java.math.BigDecimal;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

@DisplayName("수치 조건 판정")
class NumericConditionJudgeTest {

	private final ConditionJudge judge = ConditionJudgeFixtures.judge();

	@Nested
	@DisplayName("평점")
	class Gpa {

		@ParameterizedTest(name = "{0} {1} 기준에 {2} → {3}")
		@CsvSource({
				"GTE, 3.0, 3.00, MATCH", "GTE, 3.0, 2.99, MISMATCH",
				"GT, 3.0, 3.00, MISMATCH", "GT, 3.0, 3.01, MATCH",
				"LTE, 3.0, 3.00, MATCH", "LT, 3.0, 3.00, MISMATCH", "EQ, 3.0, 3.00, MATCH"})
		void comparesBoundary(Operator operator, String threshold, String actual, Result expected) {
			assertThat(judgeGpa(operator, threshold, null, semesterGpa(actual)).result()).isEqualTo(expected);
		}

		@ParameterizedTest(name = "3.0~4.0 에 {0} → {1}")
		@CsvSource({"2.99, MISMATCH", "3.00, MATCH", "4.00, MATCH", "4.01, MISMATCH"})
		void betweenIncludesBothEnds(String actual, Result expected) {
			assertThat(judgeGpa(Operator.BETWEEN, "3.0", "4.0", semesterGpa(actual)).result()).isEqualTo(expected);
		}

		@Test
		@DisplayName("직전 학기 조건을 누적 평점으로 대신하지 않는다")
		void doesNotSubstituteCumulativeForPreviousSemester() {
			UserProfile onlyCumulative = UserProfile.builder().cumulativeGpa(new BigDecimal("4.00")).build();
			assertThat(judgeNumeric(gpa(AcademicPeriod.PREVIOUS_SEMESTER, "4.5"), onlyCumulative))
					.isEqualTo(MISSING_PROFILE);
		}

		@Test
		@DisplayName("누적 조건을 직전 학기 평점으로 대신하지 않는다")
		void doesNotSubstitutePreviousSemesterForCumulative() {
			assertThat(judgeNumeric(gpa(AcademicPeriod.CUMULATIVE, "4.5"), semesterGpa("4.00")))
					.isEqualTo(MISSING_PROFILE);
		}

		@Test
		@DisplayName("두 평점이 다르면 공고의 기준 학기 평점만 쓴다")
		void usesOnlyRequestedPeriod() {
			UserProfile profile = UserProfile.builder()
					.semesterGpa(new BigDecimal("2.50")).cumulativeGpa(new BigDecimal("4.00")).build();
			assertThat(judgeNumeric(gpa(AcademicPeriod.PREVIOUS_SEMESTER, "4.5"), profile)).isEqualTo(MISMATCH);
			assertThat(judgeNumeric(gpa(AcademicPeriod.CUMULATIVE, "4.5"), profile)).isEqualTo(MATCH);
		}

		@Test
		@DisplayName("만점이나 기준 학기가 없으면 추정하지 않는다")
		void doesNotAssumeScaleOrPeriod() {
			assertThat(judgeNumeric(gpa(AcademicPeriod.PREVIOUS_SEMESTER, null), semesterGpa("4.00")))
					.isEqualTo(SOURCE_UNVERIFIED);
			assertThat(judgeNumeric(gpa(null, "4.5"), semesterGpa("4.00"))).isEqualTo(SOURCE_UNVERIFIED);
		}

		@Test
		@DisplayName("4.5가 아닌 만점은 환산하지 않는다")
		void doesNotConvertScale() {
			assertThat(judgeNumeric(gpa(AcademicPeriod.PREVIOUS_SEMESTER, "4.3"), semesterGpa("4.00")))
					.isEqualTo(UNSUPPORTED);
		}

		@Test
		@DisplayName("만점 표기의 소수 자릿수는 비교에 영향을 주지 않는다")
		void ignoresScaleDigits() {
			assertThat(judgeNumeric(gpa(AcademicPeriod.PREVIOUS_SEMESTER, "4.50"), semesterGpa("4.00")))
					.isEqualTo(MATCH);
		}

		@Test
		@DisplayName("만점을 넘는 기준값은 공고 데이터 오류로 본다")
		void rejectsThresholdAboveScale() {
			assertThat(judgeGpa(Operator.GTE, "300", null, semesterGpa("4.00"))).isEqualTo(SOURCE_UNVERIFIED);
		}

		private ConditionJudgement judgeGpa(Operator operator, String value, String upper, UserProfile profile) {
			return judgeNumeric(new Numeric(Metric.GPA, comparison(operator, value, upper),
					AcademicPeriod.PREVIOUS_SEMESTER, new BigDecimal("4.5")), profile);
		}

		private Numeric gpa(AcademicPeriod period, String scale) {
			return new Numeric(Metric.GPA, comparison(Operator.GTE, "3.0", null), period,
					scale == null ? null : new BigDecimal(scale));
		}

		private UserProfile semesterGpa(String value) {
			return UserProfile.builder().semesterGpa(new BigDecimal(value)).build();
		}
	}

	@Nested
	@DisplayName("학년과 학기")
	class Grade {

		@ParameterizedTest(name = "2학년 {0} 에 {1} → {2}")
		@CsvSource({
				"GTE, 1학년, MISMATCH", "GTE, 2학년, MATCH", "GTE, 3학년, MATCH", "GTE, 6학년, MATCH",
				"EQ, 3학년, MISMATCH", "GT, 2학년, MISMATCH", "LTE, 2학년, MATCH", "LTE, 3학년, MISMATCH"})
		void comparesYearsAsYears(Operator operator, String grade, Result expected) {
			assertThat(judgeInt(Metric.GRADE_YEAR, operator, 2, null, grade(grade)).result()).isEqualTo(expected);
		}

		@ParameterizedTest(name = "{0} {1}~{2}학기 에 3학년 → {3}")
		@CsvSource({
				"GTE, 5, , MATCH", "GTE, 6, , UNKNOWN", "GTE, 7, , MISMATCH",
				"BETWEEN, 2, 8, MATCH", "BETWEEN, 5, 6, MATCH", "BETWEEN, 6, 8, UNKNOWN", "BETWEEN, 1, 4, MISMATCH",
				"LTE, 5, , UNKNOWN", "EQ, 5, , UNKNOWN"})
		void treatsYearAsTwoSemesters(Operator operator, int value, Integer upper, Result expected) {
			ConditionJudgement judgement = judgeInt(Metric.SEMESTER, operator, value, upper, grade("3학년"));
			assertThat(judgement.result()).isEqualTo(expected);
			if (expected == Result.UNKNOWN) {
				assertThat(judgement).isEqualTo(MISSING_PROFILE);
			}
		}

		@Test
		@DisplayName("프로필에 학기까지 있으면 누적 학기 하나로 비교한다")
		void usesExactSemesterWhenPresent() {
			assertThat(judgeInt(Metric.SEMESTER, Operator.GTE, 6, null, grade("3학년 1학기"))).isEqualTo(MISMATCH);
			assertThat(judgeInt(Metric.SEMESTER, Operator.GTE, 6, null, grade("3학년 2학기"))).isEqualTo(MATCH);
		}

		@ParameterizedTest
		@NullSource
		@ValueSource(strings = {"졸업예정", "3", "2~3학년", "5학기"})
		void unreadableGradeIsMissing(String grade) {
			assertThat(judgeInt(Metric.GRADE_YEAR, Operator.GTE, 2, null, grade(grade))).isEqualTo(MISSING_PROFILE);
			assertThat(judgeInt(Metric.SEMESTER, Operator.GTE, 2, null, grade(grade))).isEqualTo(MISSING_PROFILE);
		}

		private UserProfile grade(String grade) {
			return UserProfile.builder().grade(grade).build();
		}
	}

	@ParameterizedTest(name = "3구간 이하에 {0}구간 → {1}")
	@CsvSource({"0, MATCH", "2, MATCH", "3, MATCH", "4, MISMATCH", ", UNKNOWN"})
	void comparesIncomeBracket(Integer level, Result expected) {
		UserProfile profile = UserProfile.builder().incomeLevel(level).build();
		ConditionJudgement judgement = judgeInt(Metric.INCOME_BRACKET, Operator.LTE, 3, null, profile);
		assertThat(judgement.result()).isEqualTo(expected);
		if (expected == Result.UNKNOWN) {
			assertThat(judgement).isEqualTo(MISSING_PROFILE);
		}
	}

	@Test
	@DisplayName("중위소득 비율처럼 구간 범위를 벗어난 기준값은 비교하지 않는다")
	void rejectsIncomeOutsideBrackets() {
		assertThat(judgeInt(Metric.INCOME_BRACKET, Operator.LTE, 80, null,
				UserProfile.builder().incomeLevel(5).build())).isEqualTo(SOURCE_UNVERIFIED);
	}

	@ParameterizedTest
	@EnumSource(value = Metric.class, names = {"EARNED_CREDITS", "PERCENTILE"})
	@DisplayName("프로필에 없는 이수학점과 백분위를 평점으로 추정하지 않는다")
	void metricsAbsentFromProfile(Metric metric) {
		UserProfile profile = UserProfile.builder()
				.semesterGpa(new BigDecimal("4.50")).cumulativeGpa(new BigDecimal("4.50")).build();
		assertThat(judgeInt(metric, Operator.GTE, 12, null, profile)).isEqualTo(MISSING_PROFILE);
	}

	@Test
	@DisplayName("프로필이 없으면 MISSING_PROFILE, 비교 기준이 불완전하면 SOURCE_UNVERIFIED")
	void missingInputs() {
		assertThat(judgeInt(Metric.GRADE_YEAR, Operator.GTE, 2, null, null)).isEqualTo(MISSING_PROFILE);
		assertThat(judge.judge(condition(new Numeric(Metric.GRADE_YEAR,
				comparison(Operator.GTE, "2", null), null, null)), null)).isEqualTo(MISSING_PROFILE);

		assertThat(judgeInt(Metric.GRADE_YEAR, Operator.BETWEEN, 2, null, null)).isEqualTo(SOURCE_UNVERIFIED);
		assertThat(judgeInt(Metric.GRADE_YEAR, Operator.BETWEEN, 4, 2, null)).isEqualTo(SOURCE_UNVERIFIED);
		assertThat(judgeInt(Metric.GRADE_YEAR, Operator.GTE, 2, 4, null)).isEqualTo(SOURCE_UNVERIFIED);
		assertThat(judgeInt(Metric.PERCENTILE, Operator.GTE, 101, null, null)).isEqualTo(SOURCE_UNVERIFIED);
		assertThat(judgeNumeric(new Numeric(Metric.SEMESTER, comparison(Operator.GTE, "2.5", null), null, null), null))
				.isEqualTo(SOURCE_UNVERIFIED);
		assertThat(judgeNumeric(new Numeric(Metric.GPA, null, null, null), null)).isEqualTo(SOURCE_UNVERIFIED);
	}

	private ConditionJudgement judgeInt(Metric metric, Operator operator, int value, Integer upper,
			UserProfile profile) {
		return judgeNumeric(new Numeric(metric, comparison(operator, String.valueOf(value),
				upper == null ? null : upper.toString()), null, null), profile);
	}

	private ConditionJudgement judgeNumeric(Numeric numeric, UserProfile profile) {
		return judge.judge(condition(numeric), MatchProfile.of(profile));
	}

	private static Comparison comparison(Operator operator, String value, String upper) {
		return new Comparison(operator, new BigDecimal(value), upper == null ? null : new BigDecimal(upper));
	}
}
