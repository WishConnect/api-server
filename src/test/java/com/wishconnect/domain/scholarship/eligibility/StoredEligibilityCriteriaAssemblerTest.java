package com.wishconnect.domain.scholarship.eligibility;

import static org.assertj.core.api.Assertions.assertThat;

import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.Condition;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.DataStatus;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.Manual;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.Membership;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.MembershipOperator;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.Numeric;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.Operator;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.Residence;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.Target;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.TargetType;
import com.wishconnect.domain.scholarship.entity.ConditionNecessity;
import com.wishconnect.domain.scholarship.entity.ConditionRef;
import com.wishconnect.domain.scholarship.entity.ConditionScope;
import com.wishconnect.domain.scholarship.entity.ConditionType;
import com.wishconnect.domain.scholarship.entity.Scholarship;
import com.wishconnect.domain.scholarship.entity.ScholarshipCondition;
import com.wishconnect.domain.scholarship.entity.TargetSchoolScope;
import com.wishconnect.domain.scholarship.service.StructuredConditionFactory;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class StoredEligibilityCriteriaAssemblerTest {

	private final EligibilityCriteriaAssembler assembler = new StoredEligibilityCriteriaAssembler();

	private static Scholarship scholarship(TargetSchoolScope scope, DataStatus status) {
		Scholarship scholarship = EligibilityFixtures.scholarship(1L, "장학금", "건국대학교 장학복지팀");
		scholarship.changeTargetSchools(scope,
				scope == TargetSchoolScope.SPECIFIC ? List.of(EligibilityFixtures.KONKUK) : List.of(), "건국대학교 재학생");
		scholarship.changeEligibilityDataStatus(status, "누구나 지원 가능");
		return scholarship;
	}

	private static ScholarshipCondition row(Scholarship scholarship, ConditionType type, String text) {
		return StructuredConditionFactory.create(scholarship, type, text, ConditionNecessity.REQUIRED, true, true).get(0);
	}

	private static void assertKonkukOnly(Condition condition) {
		assertThat(condition.type()).isEqualTo(ConditionType.UNIVERSITY_TYPE);
		assertThat(condition.necessity()).isEqualTo(ConditionNecessity.REQUIRED);
		assertThat(condition.criterion()).isEqualTo(new Membership(MembershipOperator.INCLUDED,
				List.of(new Target(TargetType.SCHOOL, "1", "건국대학교"))));
	}

	@Test
	@DisplayName("건국대 확정 공고에는 조건 행이 없어도 건국대 ID 필수 조건이 들어간다")
	void konkukNoticeAlwaysHasRequiredSchool() {
		EligibilityCriteria criteria = assembler.assemble(
				scholarship(TargetSchoolScope.SPECIFIC, DataStatus.EXTRACTED), List.of());

		assertThat(criteria.dataStatus()).isEqualTo(DataStatus.EXTRACTED);
		assertThat(criteria.commonConditions()).singleElement()
				.satisfies(StoredEligibilityCriteriaAssemblerTest::assertKonkukOnly);
	}

	@Test
	@DisplayName("같은 뜻의 학교 조건 행은 한 번만 넣고, 다른 요건이 붙은 행은 남긴다")
	void doesNotRepeatSchoolCondition() {
		Scholarship konkuk = scholarship(TargetSchoolScope.SPECIFIC, DataStatus.EXTRACTED);

		assertThat(assembler.assemble(konkuk, List.of(row(konkuk, ConditionType.UNIVERSITY_TYPE, "건국대학교 재학생")))
				.commonConditions()).singleElement().satisfies(StoredEligibilityCriteriaAssemblerTest::assertKonkukOnly);
		assertThat(assembler.assemble(konkuk, List.of(row(konkuk, ConditionType.UNIVERSITY_TYPE, "건국대학교 대학원 재학생")))
				.commonConditions()).hasSize(2);
	}

	@Test
	@DisplayName("일부 대학은 자동 판정하지 않는 필수 조건이 된다")
	void partialIsManual() {
		assertThat(assembler.assemble(scholarship(TargetSchoolScope.PARTIAL, DataStatus.EXTRACTED), List.of())
				.commonConditions()).singleElement()
				.satisfies(condition -> assertThat(condition.criterion()).isInstanceOf(Manual.class));
	}

	@Test
	@DisplayName("school_id 만 있고 대상 학교가 미확인이면 학교 조건을 만들지 않고 확정하지 않는다")
	void schoolIdIsNotTarget() {
		Scholarship scholarship = scholarship(TargetSchoolScope.UNKNOWN, DataStatus.EXTRACTED);
		scholarship.assignSchool(EligibilityFixtures.KONKUK);

		EligibilityCriteria criteria = assembler.assemble(scholarship,
				List.of(row(scholarship, ConditionType.GRADE_LEVEL, "2학년 이상")));

		assertThat(criteria.dataStatus()).isEqualTo(DataStatus.REVIEW_REQUIRED);
		assertThat(criteria.commonConditions()).extracting(Condition::type).containsExactly(ConditionType.GRADE_LEVEL);
	}

	@Test
	@DisplayName("단위를 저장하지 않던 행이 섞이면 공고 전체가 미검증이다")
	void legacyRowKeepsUnverified() {
		Scholarship konkuk = scholarship(TargetSchoolScope.SPECIFIC, DataStatus.EXTRACTED);
		ScholarshipCondition legacy = EligibilityFixtures.condition(konkuk, ConditionType.INCOME_CRITERIA,
				ConditionNecessity.REQUIRED, "중위소득 150% 이하");

		assertThat(assembler.assemble(konkuk, List.of(legacy)).dataStatus()).isEqualTo(DataStatus.UNVERIFIED);
	}

	@Test
	@DisplayName("제한 없음은 전국 대상이고 필수 조건이 없을 때만 유지한다")
	void noRestrictions() {
		Scholarship open = scholarship(TargetSchoolScope.NATIONWIDE, DataStatus.NO_RESTRICTIONS);

		EligibilityCriteria criteria = assembler.assemble(open, List.of());
		assertThat(criteria.dataStatus()).isEqualTo(DataStatus.NO_RESTRICTIONS);
		assertThat(criteria.noRestrictionsEvidence().quote()).isEqualTo("누구나 지원 가능");
		assertThat(assembler.assemble(open, List.of(row(open, ConditionType.GRADE_LEVEL, "2학년 이상"))).dataStatus())
				.isEqualTo(DataStatus.REVIEW_REQUIRED);
	}

	@ParameterizedTest(name = "{1} → {2} {3} {4}")
	@CsvSource(nullValues = "-", value = {
			"GRADE_LEVEL, 2학년 이상, GTE, 2, -", "GRADE_LEVEL, 3학년, EQ, 3, -", "GRADE_LEVEL, 2~4학년, BETWEEN, 2, 4",
			"GRADE_LEVEL, 3학년 이하, LTE, 3, -", "GRADE_LEVEL, 3학기 이상, GTE, 3, -",
			"INCOME_CRITERIA, 8구간 이하, LTE, 8, -", "ACADEMIC_CRITERIA, 직전학기 평점 3.5 이상, GTE, 3.5, -"})
	@DisplayName("저장된 수치를 원문 단위로 되돌린다")
	void numericUnits(ConditionType type, String text, Operator operator, java.math.BigDecimal value,
			java.math.BigDecimal upper) {
		Scholarship nationwide = scholarship(TargetSchoolScope.NATIONWIDE, DataStatus.EXTRACTED);

		Numeric numeric = (Numeric) assembler.assemble(nationwide, List.of(row(nationwide, type, text)))
				.commonConditions().get(0).criterion();

		assertThat(numeric.comparison().operator()).isEqualTo(operator);
		assertThat(numeric.comparison().value()).isEqualByComparingTo(value);
		assertThat(numeric.comparison().upperBound()).isEqualTo(upper);
	}

	@Test
	@DisplayName("거주 조건은 주체·기준·지역 ID 와 기간을 함께 옮긴다")
	void residence() {
		Scholarship nationwide = scholarship(TargetSchoolScope.NATIONWIDE, DataStatus.EXTRACTED);
		ScholarshipCondition row = row(nationwide, ConditionType.REGION_RESIDENCY, "부모가 서울특별시에 1년 이상 거주");
		StructuredConditionFactory.applyReferences(row, List.of("서울특별시"), Set.of(ConditionRef.ofId(11L)), true);

		Residence residence = (Residence) assembler.assemble(nationwide, List.of(row))
				.commonConditions().get(0).criterion();

		assertThat(residence.subject()).isEqualTo(EligibilityCriteria.ResidenceSubject.GUARDIAN);
		assertThat(residence.regions()).extracting(Target::key).containsExactly("11");
		assertThat(residence.minMonths()).isEqualTo(12);
	}

	// --- 통합 공고 ---

	private static Scholarship combined(DataStatus status) {
		Scholarship scholarship = EligibilityFixtures.scholarship(1L, "통합 공고", "가상재단", true);
		scholarship.changeTargetSchools(TargetSchoolScope.SPECIFIC, List.of(EligibilityFixtures.KONKUK), "건국대학교 재학생");
		scholarship.changeEligibilityDataStatus(status, null);
		return scholarship;
	}

	private static ScholarshipCondition common(ScholarshipCondition row) {
		row.applyRoute(ConditionScope.COMMON, null, null);
		return row;
	}

	private static ScholarshipCondition route(int number, ScholarshipCondition row) {
		row.applyRoute(ConditionScope.ROUTE, number, "전형" + number);
		return row;
	}

	private static ScholarshipCondition grade(Scholarship scholarship) {
		return row(scholarship, ConditionType.GRADE_LEVEL, "2학년 이상");
	}

	private static ScholarshipCondition income(Scholarship scholarship) {
		return row(scholarship, ConditionType.INCOME_CRITERIA, "학자금 지원구간 5구간 이하");
	}

	@Test
	@DisplayName("검수를 끝낸 통합 공고는 공통 조건과 전형별 조건으로 나눈다")
	void splitsReviewedCombinedNotice() {
		Scholarship notice = combined(DataStatus.EXTRACTED);

		EligibilityCriteria criteria = assembler.assemble(notice, List.of(route(2, income(notice)),
				common(grade(notice)), route(1, grade(notice)),
				route(1, row(notice, ConditionType.UNIVERSITY_TYPE, "건국대학교 재학생"))));

		assertThat(criteria.dataStatus()).isEqualTo(DataStatus.EXTRACTED);
		assertThat(criteria.commonConditions()).extracting(Condition::type)
				.containsExactly(ConditionType.UNIVERSITY_TYPE, ConditionType.GRADE_LEVEL);
		assertThat(criteria.routes()).extracting(route -> route.routeId() + " " + route.heading())
				.containsExactly("route-1 전형1", "route-2 전형2");
		assertThat(criteria.routes().get(0).conditions()).hasSize(2);
		assertKonkukOnly(criteria.routes().get(0).conditions().get(1));
	}

	@Test
	@DisplayName("검수 전이거나 전형 구분이 모자란 통합 공고는 전형을 넘기지 않고 조건도 대조하지 않는다")
	void keepsUnconfirmedCombinedNoticeUnsplit() {
		Scholarship waiting = combined(DataStatus.REVIEW_REQUIRED);
		assertUnsplit(waiting, List.of(route(1, grade(waiting)), route(2, income(waiting))));

		Scholarship reviewed = combined(DataStatus.EXTRACTED);
		// 전형 미확인 조건이 섞임
		assertUnsplit(reviewed, List.of(route(1, grade(reviewed)), route(2, income(reviewed)), grade(reviewed)));
		// 전형이 하나뿐
		assertUnsplit(reviewed, List.of(common(grade(reviewed)), route(1, income(reviewed))));
		// 필수 조건이 없는 전형
		assertUnsplit(reviewed, List.of(route(1, grade(reviewed)), route(2, StructuredConditionFactory.create(reviewed,
				ConditionType.INCOME_CRITERIA, "학자금 지원구간 5구간 이하", ConditionNecessity.PREFERRED, true, true).get(0))));
	}

	private void assertUnsplit(Scholarship notice, List<ScholarshipCondition> rows) {
		EligibilityCriteria criteria = assembler.assemble(notice, rows);
		assertThat(criteria.dataStatus()).isEqualTo(DataStatus.REVIEW_REQUIRED);
		assertThat(criteria.routes()).isEmpty();
		assertThat(criteria.commonConditions()).hasSize(rows.size() + 1)
				.filteredOn(condition -> condition.type() != ConditionType.UNIVERSITY_TYPE)
				.allSatisfy(condition -> assertThat(condition.criterion()).isInstanceOf(Manual.class));
	}
}
