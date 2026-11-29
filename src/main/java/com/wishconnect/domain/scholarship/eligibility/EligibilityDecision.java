package com.wishconnect.domain.scholarship.eligibility;

import java.util.List;

/** 같은 공고 자격 스냅샷과 한 사용자 프로필을 평가한 결과. */
public record EligibilityDecision(
		Status eligibilityStatus,
		List<String> matchedRouteIds,
		List<ConditionJudgement> conditionJudgements
) {
	public EligibilityDecision {
		matchedRouteIds = List.copyOf(matchedRouteIds);
		conditionJudgements = List.copyOf(conditionJudgements);
	}

	public enum Status {
		ELIGIBLE, NEEDS_VERIFICATION, INELIGIBLE
	}

	/** unknownReason은 UNKNOWN일 때 필수, 다른 결과에서는 null이다. */
	public record ConditionJudgement(String conditionId, Result result, UnknownReason unknownReason) { }

	public enum Result {
		MATCH, MISMATCH, UNKNOWN
	}

	public enum UnknownReason {
		MISSING_PROFILE, SOURCE_UNVERIFIED, UNSUPPORTED_CONDITION
	}
}
