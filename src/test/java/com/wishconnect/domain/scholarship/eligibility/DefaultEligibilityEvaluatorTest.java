package com.wishconnect.domain.scholarship.eligibility;

import static com.wishconnect.domain.scholarship.eligibility.EligibilityDecision.Result.MATCH;
import static com.wishconnect.domain.scholarship.eligibility.EligibilityDecision.Result.MISMATCH;
import static com.wishconnect.domain.scholarship.eligibility.EligibilityDecision.Result.UNKNOWN;
import static com.wishconnect.domain.scholarship.eligibility.EligibilityDecision.Status.ELIGIBLE;
import static com.wishconnect.domain.scholarship.eligibility.EligibilityDecision.Status.INELIGIBLE;
import static com.wishconnect.domain.scholarship.eligibility.EligibilityDecision.Status.NEEDS_VERIFICATION;
import static org.assertj.core.api.Assertions.assertThat;

import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.ApplicationRoute;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.Condition;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.DataStatus;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.Evidence;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.Manual;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.ManualReason;
import com.wishconnect.domain.scholarship.eligibility.EligibilityDecision.ConditionJudgement;
import com.wishconnect.domain.scholarship.eligibility.EligibilityDecision.Result;
import com.wishconnect.domain.scholarship.eligibility.EligibilityDecision.Status;
import com.wishconnect.domain.scholarship.eligibility.EligibilityDecision.UnknownReason;
import com.wishconnect.domain.scholarship.entity.ConditionNecessity;
import com.wishconnect.domain.scholarship.entity.ConditionType;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

class DefaultEligibilityEvaluatorTest {

	private static final Evidence QUOTE = new Evidence(null, "지원 자격 제한 없음");

	private final EligibilityEvaluator evaluator = new DefaultEligibilityEvaluator();

	@ParameterizedTest(name = "필수 {0}·{1} → {2}")
	@CsvSource({
			"MATCH,MATCH,ELIGIBLE",
			"MATCH,UNKNOWN,NEEDS_VERIFICATION",
			"MATCH,MISMATCH,INELIGIBLE",
			"UNKNOWN,MISMATCH,INELIGIBLE"})
	@DisplayName("필수 조건은 모두 충족해야 하고 하나라도 불충족이면 미충족이다")
	void requiredConditions(Result first, Result second, Status expected) {
		assertThat(statusOf(extracted(List.of(required("a"), required("b"))), judged("a", first), judged("b", second)))
				.isEqualTo(expected);
	}

	@ParameterizedTest
	@EnumSource(Result.class)
	@DisplayName("우대 조건의 판정은 최종 상태를 바꾸지 않는다")
	void preferredIsIgnored(Result preferred) {
		assertThat(statusOf(extracted(List.of(required("a"), preferred("p"))),
				judged("a", MATCH), judged("p", preferred))).isEqualTo(ELIGIBLE);
	}

	@ParameterizedTest(name = "공통 {0}, A {1}, B {2} → {3}")
	@CsvSource({
			"MATCH,MISMATCH,MATCH,ELIGIBLE",
			"MATCH,UNKNOWN,MATCH,ELIGIBLE",
			"MATCH,MISMATCH,UNKNOWN,NEEDS_VERIFICATION",
			"MATCH,MISMATCH,MISMATCH,INELIGIBLE",
			"UNKNOWN,MISMATCH,MATCH,NEEDS_VERIFICATION",
			"UNKNOWN,MISMATCH,MISMATCH,INELIGIBLE",
			"MISMATCH,MATCH,MATCH,INELIGIBLE"})
	@DisplayName("공통 필수 AND (전형 A OR 전형 B)")
	void commonAndRoutes(Result common, Result a, Result b, Status expected) {
		EligibilityCriteria criteria = extracted(List.of(required("c")),
				route("A", required("a")), route("B", required("b")));

		assertThat(statusOf(criteria, judged("c", common), judged("a", a), judged("b", b))).isEqualTo(expected);
	}

	@Test
	@DisplayName("matchedRouteIds 에는 전형 자체의 필수 조건을 모두 충족한 경로만 담는다")
	void matchedRoutes() {
		EligibilityCriteria criteria = extracted(List.of(required("c")),
				route("A", required("a")), route("B", required("b"), preferred("p")));

		assertThat(evaluator.evaluate(criteria, List.of(judged("c", UNKNOWN), judged("a", MISMATCH),
				judged("b", MATCH), judged("p", MISMATCH))).matchedRouteIds()).containsExactly("B");
	}

	@Test
	@DisplayName("누락되거나 서로 엇갈린 판정은 확인 필요이고, 결과에는 모든 조건이 들어간다")
	void missingOrConflictingJudgement() {
		EligibilityCriteria criteria = extracted(List.of(required("a"), required("b")));

		EligibilityDecision missing = evaluator.evaluate(criteria, List.of(judged("a", MATCH)));
		assertThat(missing.eligibilityStatus()).isEqualTo(NEEDS_VERIFICATION);
		assertThat(missing.conditionJudgements()).extracting(ConditionJudgement::conditionId)
				.containsExactly("a", "b");
		assertThat(missing.conditionJudgements().get(1).unknownReason()).isNotNull();

		assertThat(statusOf(criteria, judged("a", MATCH), judged("b", MATCH), judged("b", MISMATCH)))
				.isEqualTo(NEEDS_VERIFICATION);
	}

	@ParameterizedTest
	@EnumSource(value = DataStatus.class, names = {"UNVERIFIED", "REVIEW_REQUIRED"})
	@DisplayName("원문을 확인하지 못한 공고는 조건 판정과 무관하게 확인 필요다")
	void unverifiedSource(DataStatus dataStatus) {
		EligibilityCriteria criteria = new EligibilityCriteria(dataStatus, null, List.of(required("a")), List.of());

		assertThat(statusOf(criteria, judged("a", MATCH))).isEqualTo(NEEDS_VERIFICATION);
		assertThat(statusOf(criteria, judged("a", MISMATCH))).isEqualTo(NEEDS_VERIFICATION);
	}

	@Test
	@DisplayName("제한 없음은 근거가 있고 필수 조건과 모순되지 않을 때만 지원 가능이다")
	void noRestrictions() {
		assertThat(statusOf(noRestrictions(QUOTE, preferred("p")), judged("p", MISMATCH))).isEqualTo(ELIGIBLE);
		assertThat(statusOf(noRestrictions(null))).isEqualTo(NEEDS_VERIFICATION);
		assertThat(statusOf(noRestrictions(QUOTE, required("a")), judged("a", MATCH)))
				.isEqualTo(NEEDS_VERIFICATION);
	}

	@Test
	@DisplayName("필수 조건이 없는 EXTRACTED 와 필수 조건이 없는 전형은 지원 가능으로 만들지 않는다")
	void malformedExtracted() {
		assertThat(statusOf(extracted(List.of()))).isEqualTo(NEEDS_VERIFICATION);
		assertThat(statusOf(extracted(List.of(preferred("p"))), judged("p", MATCH))).isEqualTo(NEEDS_VERIFICATION);
		assertThat(statusOf(extracted(List.of(required("c")), route("A")), judged("c", MATCH)))
				.isEqualTo(NEEDS_VERIFICATION);
	}

	private Status statusOf(EligibilityCriteria criteria, ConditionJudgement... judgements) {
		return evaluator.evaluate(criteria, List.of(judgements)).eligibilityStatus();
	}

	private static EligibilityCriteria extracted(List<Condition> common, ApplicationRoute... routes) {
		return new EligibilityCriteria(DataStatus.EXTRACTED, null, common, List.of(routes));
	}

	private static EligibilityCriteria noRestrictions(Evidence evidence, Condition... conditions) {
		return new EligibilityCriteria(DataStatus.NO_RESTRICTIONS, evidence, List.of(conditions), List.of());
	}

	private static ApplicationRoute route(String id, Condition... conditions) {
		return new ApplicationRoute(id, "전형 " + id, List.of(conditions));
	}

	private static Condition required(String id) {
		return condition(id, ConditionNecessity.REQUIRED);
	}

	private static Condition preferred(String id) {
		return condition(id, ConditionNecessity.PREFERRED);
	}

	private static Condition condition(String id, ConditionNecessity necessity) {
		return new Condition(id, ConditionType.SPECIFIC_QUALIFICATION, necessity,
				new Manual(ManualReason.UNSUPPORTED_CONDITION), null);
	}

	private static ConditionJudgement judged(String id, Result result) {
		return new ConditionJudgement(id, result, result == UNKNOWN ? UnknownReason.MISSING_PROFILE : null);
	}
}
