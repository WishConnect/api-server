package com.wishconnect.domain.scholarship.eligibility;

import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.Condition;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.Criterion;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.Manual;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.ManualReason;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.Membership;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.Numeric;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.Residence;
import com.wishconnect.domain.scholarship.eligibility.EligibilityDecision.ConditionJudgement;
import com.wishconnect.domain.scholarship.eligibility.EligibilityDecision.UnknownReason;
import com.wishconnect.domain.scholarship.util.MatchProfile;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 계약 v1의 조건 판정기. 규칙은 docs/scholarship-eligibility-v1.md에 있다.
 *
 * <p>조건 하나의 오류가 추천 전체를 멈추지 않도록 예상하지 못한 예외는 UNKNOWN으로 바꾼다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DefaultConditionJudge implements ConditionJudge {

	private final MembershipJudge membershipJudge;
	private final ResidenceJudge residenceJudge;

	@Override
	public ConditionJudgement judge(Condition condition, MatchProfile profile) {
		String conditionId = condition == null ? null : condition.conditionId();
		Criterion criterion = condition == null ? null : condition.criterion();
		Outcome outcome;
		try {
			outcome = evaluate(criterion, profile == null ? MatchProfile.of(null) : profile);
		} catch (RuntimeException e) {
			// 예외 메시지에는 프로필 값이 섞일 수 있어 종류만 남긴다.
			log.warn("[ConditionJudge] 판정 실패. conditionId={} criterion={} error={}", conditionId,
					criterion == null ? null : criterion.getClass().getSimpleName(), e.getClass().getSimpleName());
			outcome = Outcome.unknown(UnknownReason.UNSUPPORTED_CONDITION);
		}
		return new ConditionJudgement(conditionId, outcome.result(), outcome.unknownReason());
	}

	private Outcome evaluate(Criterion criterion, MatchProfile profile) {
		if (criterion == null) {
			return Outcome.unknown(UnknownReason.SOURCE_UNVERIFIED);
		}
		if (criterion instanceof Numeric numeric) {
			return NumericJudge.judge(numeric, profile.profile());
		}
		if (criterion instanceof Membership membership) {
			return membershipJudge.judge(membership, profile);
		}
		if (criterion instanceof Residence residence) {
			return residenceJudge.judge(residence, profile);
		}
		if (criterion instanceof Manual manual && manual.reason() != ManualReason.UNSUPPORTED_CONDITION) {
			return Outcome.unknown(UnknownReason.SOURCE_UNVERIFIED);
		}
		return Outcome.unknown(UnknownReason.UNSUPPORTED_CONDITION);
	}
}
