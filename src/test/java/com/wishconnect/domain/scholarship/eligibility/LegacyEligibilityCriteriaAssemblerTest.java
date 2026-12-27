package com.wishconnect.domain.scholarship.eligibility;

import static com.wishconnect.domain.scholarship.eligibility.EligibilityFixtures.condition;
import static com.wishconnect.domain.scholarship.eligibility.EligibilityFixtures.scholarship;
import static org.assertj.core.api.Assertions.assertThat;

import com.wishconnect.domain.common.entity.MajorCategory;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.AcademicPeriod;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.Condition;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.Criterion;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.DataStatus;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.Evidence;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.Manual;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.ManualReason;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.Membership;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.MembershipOperator;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.Metric;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.Numeric;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.Operator;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.Target;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.TargetType;
import com.wishconnect.domain.scholarship.entity.ConditionNecessity;
import com.wishconnect.domain.scholarship.entity.ConditionOperator;
import com.wishconnect.domain.scholarship.entity.ConditionRef;
import com.wishconnect.domain.scholarship.entity.ConditionType;
import com.wishconnect.domain.scholarship.entity.Scholarship;
import com.wishconnect.domain.scholarship.entity.ScholarshipCondition;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.test.util.ReflectionTestUtils;

class LegacyEligibilityCriteriaAssemblerTest {

	private static final Criterion UNVERIFIED = new Manual(ManualReason.SOURCE_UNVERIFIED);

	private final EligibilityCriteriaAssembler assembler = new LegacyEligibilityCriteriaAssembler();
	private final Scholarship scholarship = scholarship(1L, "가상 장학금", "가상재단");

	@Test
	@DisplayName("조건이 없어도 제한 없음으로 보지 않고 UNVERIFIED 로 공급한다")
	void emptyConditionsStayUnverified() {
		EligibilityCriteria criteria = assembler.assemble(scholarship, List.of());

		assertThat(criteria.dataStatus()).isEqualTo(DataStatus.UNVERIFIED);
		assertThat(criteria.noRestrictionsEvidence()).isNull();
		assertThat(criteria.commonConditions()).isEmpty();
		assertThat(criteria.routes()).isEmpty();
	}

	@Test
	@DisplayName("모든 조건을 순서대로 옮기고 식별자·필수 여부·원문을 보존한다. 출처는 비운다")
	void preservesEveryRow() {
		ScholarshipCondition required = row(ConditionType.INCOME_CRITERIA, "소득 8분위 이하", ConditionOperator.LTE, 8, null);
		ScholarshipCondition preferred = condition(scholarship, ConditionType.SPECIFIC_QUALIFICATION,
				ConditionNecessity.PREFERRED, "봉사활동 실적 우대");
		ScholarshipCondition blank = condition(scholarship, ConditionType.RECOMMENDATION_REQUIRED,
				ConditionNecessity.REQUIRED, " ");

		EligibilityCriteria criteria = assembler.assemble(scholarship, List.of(required, preferred, blank));

		assertThat(criteria.dataStatus()).isEqualTo(DataStatus.UNVERIFIED);
		assertThat(criteria.commonConditions()).extracting(Condition::conditionId).containsExactly(
				required.getId().toString(), preferred.getId().toString(), blank.getId().toString());
		assertThat(criteria.commonConditions()).extracting(Condition::necessity).containsExactly(
				ConditionNecessity.REQUIRED, ConditionNecessity.PREFERRED, ConditionNecessity.REQUIRED);
		assertThat(criteria.commonConditions()).extracting(Condition::evidence).containsExactly(
				new Evidence(null, "소득 8분위 이하"), new Evidence(null, "봉사활동 실적 우대"), null);
	}

	@Test
	@DisplayName("저장 전 행도 스냅샷 안에서 식별자가 겹치지 않는다")
	void unsavedRowsGetUniqueIds() {
		ScholarshipCondition first = condition(scholarship, ConditionType.RESTRICTION, ConditionNecessity.REQUIRED, "가");
		ScholarshipCondition second = condition(scholarship, ConditionType.RESTRICTION, ConditionNecessity.REQUIRED, "나");
		ReflectionTestUtils.setField(first, "id", null);
		ReflectionTestUtils.setField(second, "id", null);

		assertThat(assembler.assemble(scholarship, List.of(first, second)).commonConditions())
				.extracting(Condition::conditionId).doesNotHaveDuplicates().doesNotContainNull();
	}

	@Test
	@DisplayName("school_id 는 공고를 낸 학교라 대상 학교 조건을 만들지 않는다")
	void postingSchoolIsNotTarget() {
		scholarship.assignSchool(EligibilityFixtures.KONKUK);

		assertThat(assembler.assemble(scholarship, List.of()).commonConditions()).isEmpty();
	}

	@Test
	@DisplayName("통합 공고는 조건의 소속을 알 수 없어 정형 문구도 Manual 로 둔다")
	void combinedNoticeStaysManual() {
		Scholarship combined = scholarship(2L, "통합 공고", "가상재단", true);

		EligibilityCriteria criteria = assembler.assemble(combined,
				List.of(row(ConditionType.INCOME_CRITERIA, "소득 8분위 이하", ConditionOperator.LTE, 8, null)));

		assertThat(criteria.commonConditions()).extracting(Condition::criterion).containsExactly(UNVERIFIED);
	}

	@ParameterizedTest
	@CsvSource({
			"INCOME_CRITERIA, 소득 8분위 이하, LTE, 8, , INCOME_BRACKET, LTE, 8,",
			"INCOME_CRITERIA, 학자금지원 5구간 이내, LTE, 5, , INCOME_BRACKET, LTE, 5,",
			"INCOME_CRITERIA, 소득 8분위 이하, EQ, , , INCOME_BRACKET, LTE, 8,",
			"GRADE_LEVEL, 2학년 이상, GTE, 3, , GRADE_YEAR, GTE, 2,",
			"GRADE_LEVEL, 3학년 이하, LTE, 6, , GRADE_YEAR, LTE, 3,",
			"GRADE_LEVEL, 2학년, BETWEEN, 3, 4, GRADE_YEAR, EQ, 2,",
			"GRADE_LEVEL, 2~4학년, BETWEEN, 3, 8, GRADE_YEAR, BETWEEN, 2, 4",
			"GRADE_LEVEL, 대학2학기~대학8학기, BETWEEN, 2, 8, SEMESTER, BETWEEN, 2, 8",
			"GRADE_LEVEL, 3학기 이상, GTE, 3, , SEMESTER, GTE, 3,",
	})
	@DisplayName("문장 전체가 정형 문구이고 저장값과 맞으면 원문 단위의 수치로 바꾼다")
	void convertsUnambiguousNumbers(ConditionType type, String text, ConditionOperator stored, Integer value,
			Integer max, Metric metric, Operator operator, BigDecimal expected, BigDecimal upper) {
		assertThat(convert(row(type, text, stored, value, max))).isEqualTo(new Numeric(metric,
				new EligibilityCriteria.Comparison(operator, expected, upper), null, null));
	}

	@ParameterizedTest
	@CsvSource({
			"직전 학기 평점 3.0 이상, 300, GPA, 3.0, PREVIOUS_SEMESTER,",
			"직전학기 평점평균 3.5 이상인 자, 350, GPA, 3.5, PREVIOUS_SEMESTER,",
			"누적 평점 3.25/4.5 이상, 325, GPA, 3.25, CUMULATIVE, 4.5",
			"평점 3.0 이상 (4.3 만점), 300, GPA, 3.0, , 4.3",
			"직전학기 12학점 이상 이수, 12, EARNED_CREDITS, 12, PREVIOUS_SEMESTER,",
			"백분위 80점 이상, , PERCENTILE, 80, ,",
	})
	@DisplayName("성적은 평점·이수학점·백분위를 나누고 학기와 만점은 문장에 있을 때만 넣는다")
	void convertsAcademicMetrics(String text, Integer stored, Metric metric, BigDecimal value,
			AcademicPeriod period, BigDecimal scale) {
		assertThat(convert(row(ConditionType.ACADEMIC_CRITERIA, text, ConditionOperator.GTE, stored, null)))
				.isEqualTo(new Numeric(metric, new EligibilityCriteria.Comparison(Operator.GTE, value, null),
						period, scale));
	}

	@ParameterizedTest
	@CsvSource({
			"INCOME_CRITERIA, 중위소득 150% 이하, LTE, 150,",
			"INCOME_CRITERIA, 소득 8분위 미만, LTE, 8,",
			"INCOME_CRITERIA, 소득 3분위 이하 또는 기초생활수급자, LTE, 3,",
			"INCOME_CRITERIA, 소득 8분위 이하, LTE, 6,",
			"GRADE_LEVEL, 2학년 이상, BETWEEN, 3, 4",
			"GRADE_LEVEL, 2학년 이상 재학생, GTE, 3,",
			"GRADE_LEVEL, 2026-2학기 재학생, EQ, ,",
			"ACADEMIC_CRITERIA, 평점 3.0 이상 및 12학점 이상 이수, GTE, 300,",
			"ACADEMIC_CRITERIA, 평점 4.4/4.3 이상, GTE, 440,",
			"ACADEMIC_CRITERIA, 성적 80점 이상, GTE, 8000,",
			"UNIVERSITY_TYPE, 건국대학교 재학생, EQ, ,",
			"RECOMMENDATION_REQUIRED, 학교장 추천서, EQ, ,",
	})
	@DisplayName("일부만 읽히거나 저장값과 어긋나는 문장은 Manual(SOURCE_UNVERIFIED) 로 둔다")
	void keepsAmbiguousRowsManual(ConditionType type, String text, ConditionOperator operator,
			Integer value, Integer max) {
		assertThat(convert(row(type, text, operator, value, max))).isEqualTo(UNVERIFIED);
	}

	@Test
	@DisplayName("지역·특수 자격은 참조가 있어도 Manual 이다. 거주 기간과 빠진 라벨을 알 수 없다")
	void refsAloneAreNotEnough() {
		assertThat(convert(row(ConditionType.REGION_RESIDENCY, "거창군 3년 이상 계속 거주", ConditionOperator.GTE, 3, null,
				ConditionRef.ofId(48L)))).isEqualTo(UNVERIFIED);
		assertThat(convert(row(ConditionType.SPECIFIC_QUALIFICATION, "기초생활수급자 또는 성적 우수자", ConditionOperator.EQ,
				null, null, ConditionRef.ofId(5L)))).isEqualTo(UNVERIFIED);
	}

	@Test
	@DisplayName("전공은 계열 이름만 나열하고 참조가 전부 있을 때만 바꾼다")
	void majorCategoryOnlyWhenComplete() {
		ConditionRef engineering = ConditionRef.ofCode(MajorCategory.ENGINEERING.name());
		ConditionRef science = ConditionRef.ofCode(MajorCategory.NATURAL_SCIENCE.name());

		assertThat(convert(row(ConditionType.MAJOR_FIELD, "공학계열/자연과학계열", ConditionOperator.EQ, null, null,
				engineering, science))).isEqualTo(new Membership(MembershipOperator.INCLUDED, List.of(
						new Target(TargetType.MAJOR_CATEGORY, "ENGINEERING", "공학계열"),
						new Target(TargetType.MAJOR_CATEGORY, "NATURAL_SCIENCE", "자연과학계열"))));
		// 참조가 하나 빠졌다. 그대로 쓰면 자연과학계열 학생이 불충족이 된다.
		assertThat(convert(row(ConditionType.MAJOR_FIELD, "공학계열/자연과학계열", ConditionOperator.EQ, null, null,
				engineering))).isEqualTo(UNVERIFIED);
		// 이슈 #1873: 세부 전공을 계열로 넓히지 않는다.
		assertThat(convert(EligibilityFixtures.notice1873().conditions().get(0))).isEqualTo(UNVERIFIED);
	}

	@Test
	@DisplayName("휴학생 제외만 재학 상태 제한으로 바꾸고 다른 제한이 섞이면 Manual 이다")
	void onLeaveExclusion() {
		ConditionRef onLeave = ConditionRef.ofCode("ON_LEAVE");

		assertThat(convert(row(ConditionType.RESTRICTION, "휴학생 제외", ConditionOperator.EQ, null, null, onLeave)))
				.isEqualTo(new Membership(MembershipOperator.EXCLUDED,
						List.of(new Target(TargetType.ENROLLMENT_STATUS, "ON_LEAVE", "휴학생"))));
		assertThat(convert(row(ConditionType.RESTRICTION, "휴학생 및 중복 수혜자 제외", ConditionOperator.EQ, null, null,
				onLeave))).isEqualTo(UNVERIFIED);
	}

	@Test
	@DisplayName("지원 유형은 저장값이 필수여도 우대로 전달한다")
	void financialAidIsAlwaysPreferred() {
		Condition result = assembler.assemble(scholarship, List.of(row(ConditionType.FINANCIAL_AID_TYPE, "생활비 지원",
				ConditionOperator.EQ, null, null, ConditionRef.ofId(7L)))).commonConditions().get(0);

		assertThat(result.necessity()).isEqualTo(ConditionNecessity.PREFERRED);
		assertThat(result.criterion()).isEqualTo(new Membership(MembershipOperator.INCLUDED,
				List.of(new Target(TargetType.FINANCIAL_AID_TYPE, "7", null))));
	}

	private Criterion convert(ScholarshipCondition row) {
		return assembler.assemble(scholarship, List.of(row)).commonConditions().get(0).criterion();
	}

	private ScholarshipCondition row(ConditionType type, String text, ConditionOperator operator,
			Integer value, Integer max, ConditionRef... refs) {
		return condition(scholarship, type, ConditionNecessity.REQUIRED, text, operator, value, max, refs);
	}
}
