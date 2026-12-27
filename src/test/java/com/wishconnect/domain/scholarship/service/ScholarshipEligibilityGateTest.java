package com.wishconnect.domain.scholarship.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.wishconnect.domain.scholarship.eligibility.DefaultEligibilityEvaluator;
import com.wishconnect.domain.scholarship.eligibility.EligibilityAssessment;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.ApplicationRoute;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.Condition;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.DataStatus;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.Manual;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.ManualReason;
import com.wishconnect.domain.scholarship.eligibility.EligibilityDecision.ConditionJudgement;
import com.wishconnect.domain.scholarship.eligibility.EligibilityDecision.Result;
import com.wishconnect.domain.scholarship.eligibility.EligibilityDecision.UnknownReason;
import com.wishconnect.domain.scholarship.entity.ConditionNecessity;
import com.wishconnect.domain.scholarship.entity.ConditionType;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * "나와 상관없는 공고" 관문 검증.
 *
 * <p>인천대에 다니지 않는데 인천대 장학금이, 서울에 사는데 울산 장학금이 뜨던 문제를 막되,
 * 우대 조건이나 공고를 낸 학교만 보고 숨기지 않는다.
 */
class ScholarshipEligibilityGateTest {

	private final ScholarshipEligibilityGate gate = new ScholarshipEligibilityGate();

	@ParameterizedTest
	@EnumSource(value = ConditionType.class, names = {"UNIVERSITY_TYPE", "REGION_RESIDENCY"})
	@DisplayName("필수 학교·지역이 다르면 미충족 목록에도 올리지 않는다")
	void hidesOtherSchoolOrRegion(ConditionType type) {
		assertThat(gate.belongsTo(assess(List.of(new Judged("a", type, ConditionNecessity.REQUIRED,
				Result.MISMATCH))))).isFalse();
	}

	@ParameterizedTest
	@EnumSource(value = ConditionType.class, names = {"UNIVERSITY_TYPE", "REGION_RESIDENCY"})
	@DisplayName("학교·지역이 우대이거나 확인되지 않았으면 숨기지 않는다")
	void keepsPreferredOrUnknown(ConditionType type) {
		Judged incomeMismatch = new Judged("income", ConditionType.INCOME_CRITERIA,
				ConditionNecessity.REQUIRED, Result.MISMATCH);

		assertThat(gate.belongsTo(assess(List.of(incomeMismatch,
				new Judged("a", type, ConditionNecessity.PREFERRED, Result.MISMATCH))))).isTrue();
		assertThat(gate.belongsTo(assess(List.of(incomeMismatch,
				new Judged("a", type, ConditionNecessity.REQUIRED, Result.UNKNOWN))))).isTrue();
	}

	@Test
	@DisplayName("소득처럼 학교·지역이 아닌 조건만 어긋나면 미충족 목록에 남긴다")
	void keepsOtherMismatch() {
		assertThat(gate.belongsTo(assess(List.of(new Judged("a", ConditionType.INCOME_CRITERIA,
				ConditionNecessity.REQUIRED, Result.MISMATCH))))).isTrue();
	}

	@Test
	@DisplayName("전형이 여러 개면 모든 전형이 다른 학교·지역 전용일 때만 숨긴다")
	void routes() {
		Judged otherSchool = new Judged("a", ConditionType.UNIVERSITY_TYPE,
				ConditionNecessity.REQUIRED, Result.MISMATCH);
		Judged otherRegion = new Judged("b", ConditionType.REGION_RESIDENCY,
				ConditionNecessity.REQUIRED, Result.MISMATCH);
		Judged lowGpa = new Judged("b", ConditionType.ACADEMIC_CRITERIA,
				ConditionNecessity.REQUIRED, Result.MISMATCH);

		assertThat(gate.belongsTo(assess(List.of(), List.of(otherSchool), List.of(otherRegion)))).isFalse();
		assertThat(gate.belongsTo(assess(List.of(), List.of(otherSchool), List.of(lowGpa)))).isTrue();
	}

	private record Judged(String id, ConditionType type, ConditionNecessity necessity, Result result) {

		Condition condition() {
			return new Condition(id, type, necessity, new Manual(ManualReason.UNSUPPORTED_CONDITION), null);
		}

		ConditionJudgement judgement() {
			return new ConditionJudgement(id, result,
					result == Result.UNKNOWN ? UnknownReason.MISSING_PROFILE : null);
		}
	}

	@SafeVarargs
	private static EligibilityAssessment assess(List<Judged> common, List<Judged>... routes) {
		List<ApplicationRoute> applicationRoutes = Arrays.stream(routes)
				.map(route -> new ApplicationRoute(route.get(0).id(), null,
						route.stream().map(Judged::condition).toList()))
				.toList();
		EligibilityCriteria criteria = new EligibilityCriteria(DataStatus.EXTRACTED, null,
				common.stream().map(Judged::condition).toList(), applicationRoutes);
		List<ConditionJudgement> judgements = java.util.stream.Stream.concat(common.stream(),
				Arrays.stream(routes).flatMap(List::stream)).map(Judged::judgement).toList();
		return new EligibilityAssessment(criteria,
				new DefaultEligibilityEvaluator().evaluate(criteria, judgements), List.of());
	}
}
