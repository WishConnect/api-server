package com.wishconnect.domain.scholarship.eligibility;

import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.ApplicationRoute;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.Condition;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.Evidence;
import com.wishconnect.domain.scholarship.eligibility.EligibilityDecision.ConditionJudgement;
import com.wishconnect.domain.scholarship.eligibility.EligibilityDecision.Result;
import com.wishconnect.domain.scholarship.eligibility.EligibilityDecision.Status;
import com.wishconnect.domain.scholarship.eligibility.EligibilityDecision.UnknownReason;
import com.wishconnect.domain.scholarship.entity.ConditionNecessity;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.stereotype.Component;

/**
 * 계약 v1 의 결합 규칙. 공통 필수 AND (전형 A OR 전형 B …).
 *
 * <p>입력을 그대로 믿지 않는다. 계약에 어긋나거나 정보가 빠진 스냅샷은 지원 가능으로 만들지 않고
 * 확인 필요로 둔다.
 */
@Component
public class DefaultEligibilityEvaluator implements EligibilityEvaluator {

	@Override
	public EligibilityDecision evaluate(EligibilityCriteria criteria, List<ConditionJudgement> judgements) {
		Map<String, ConditionJudgement> byId = judgements.stream().collect(Collectors.toMap(
				ConditionJudgement::conditionId, Function.identity(),
				(first, second) -> first.result() == second.result() ? first : missing(first.conditionId())));

		List<ConditionJudgement> completed = allConditions(criteria)
				.map(condition -> byId.getOrDefault(condition.conditionId(), missing(condition.conditionId())))
				.toList();
		List<String> matchedRouteIds = criteria.routes().stream()
				.filter(route -> routeResult(route, byId) == Result.MATCH)
				.map(ApplicationRoute::routeId)
				.toList();
		return new EligibilityDecision(statusOf(criteria, byId), matchedRouteIds, completed);
	}

	private static Status statusOf(EligibilityCriteria criteria, Map<String, ConditionJudgement> byId) {
		return switch (criteria.dataStatus()) {
			case UNVERIFIED, REVIEW_REQUIRED -> Status.NEEDS_VERIFICATION;
			case NO_RESTRICTIONS -> hasQuote(criteria.noRestrictionsEvidence()) && !hasRequired(criteria)
					? Status.ELIGIBLE : Status.NEEDS_VERIFICATION;
			case EXTRACTED -> hasRequired(criteria)
					? toStatus(extractedResult(criteria, byId)) : Status.NEEDS_VERIFICATION;
		};
	}

	private static Result extractedResult(EligibilityCriteria criteria, Map<String, ConditionJudgement> byId) {
		Result common = allRequired(criteria.commonConditions(), byId);
		if (criteria.routes().isEmpty() || common == Result.MISMATCH) {
			return common;
		}
		List<Result> routes = criteria.routes().stream().map(route -> routeResult(route, byId)).toList();
		if (routes.contains(Result.MATCH)) {
			return common;
		}
		return routes.contains(Result.UNKNOWN) ? Result.UNKNOWN : Result.MISMATCH;
	}

	/** 필수 조건이 없는 전형은 계약 위반이라 충족으로 보지 않는다. */
	private static Result routeResult(ApplicationRoute route, Map<String, ConditionJudgement> byId) {
		return route.conditions().stream().anyMatch(DefaultEligibilityEvaluator::isRequired)
				? allRequired(route.conditions(), byId) : Result.UNKNOWN;
	}

	private static Result allRequired(List<Condition> conditions, Map<String, ConditionJudgement> byId) {
		List<Result> results = conditions.stream()
				.filter(DefaultEligibilityEvaluator::isRequired)
				.map(condition -> byId.getOrDefault(condition.conditionId(), missing(condition.conditionId())).result())
				.toList();
		if (results.contains(Result.MISMATCH)) {
			return Result.MISMATCH;
		}
		return results.contains(Result.UNKNOWN) ? Result.UNKNOWN : Result.MATCH;
	}

	private static Status toStatus(Result result) {
		return switch (result) {
			case MATCH -> Status.ELIGIBLE;
			case MISMATCH -> Status.INELIGIBLE;
			case UNKNOWN -> Status.NEEDS_VERIFICATION;
		};
	}

	private static boolean hasRequired(EligibilityCriteria criteria) {
		return allConditions(criteria).anyMatch(DefaultEligibilityEvaluator::isRequired);
	}

	private static boolean isRequired(Condition condition) {
		return condition.necessity() != ConditionNecessity.PREFERRED;
	}

	private static boolean hasQuote(Evidence evidence) {
		return evidence != null && evidence.quote() != null && !evidence.quote().isBlank();
	}

	private static Stream<Condition> allConditions(EligibilityCriteria criteria) {
		return Stream.concat(criteria.commonConditions().stream(),
				criteria.routes().stream().flatMap(route -> route.conditions().stream()));
	}

	private static ConditionJudgement missing(String conditionId) {
		return new ConditionJudgement(conditionId, Result.UNKNOWN, UnknownReason.UNSUPPORTED_CONDITION);
	}
}
