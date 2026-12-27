package com.wishconnect.domain.scholarship.eligibility;


import static org.mockito.Mockito.mock;

import com.wishconnect.domain.common.repository.MajorRepository;
import com.wishconnect.domain.common.repository.RegionRepository;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.Condition;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.Criterion;
import com.wishconnect.domain.scholarship.eligibility.EligibilityDecision.ConditionJudgement;
import com.wishconnect.domain.scholarship.eligibility.EligibilityDecision.Result;
import com.wishconnect.domain.scholarship.eligibility.EligibilityDecision.UnknownReason;
import com.wishconnect.domain.scholarship.entity.ConditionNecessity;
import com.wishconnect.domain.scholarship.entity.ConditionType;

/** 조건 판정 테스트의 공통 입력과 기대 결과. */
final class ConditionJudgeFixtures {

	static final String CONDITION_ID = "condition-1";

	static final ConditionJudgement MATCH = new ConditionJudgement(CONDITION_ID, Result.MATCH, null);
	static final ConditionJudgement MISMATCH = new ConditionJudgement(CONDITION_ID, Result.MISMATCH, null);
	static final ConditionJudgement MISSING_PROFILE = unknown(UnknownReason.MISSING_PROFILE);
	static final ConditionJudgement SOURCE_UNVERIFIED = unknown(UnknownReason.SOURCE_UNVERIFIED);
	static final ConditionJudgement UNSUPPORTED = unknown(UnknownReason.UNSUPPORTED_CONDITION);

	private ConditionJudgeFixtures() {
	}

	/** 마스터 조회가 필요 없는 조건용. */
	static ConditionJudge judge() {
		return judge(mock(MajorRepository.class), mock(RegionRepository.class));
	}

	static ConditionJudge judge(MajorRepository majors, RegionRepository regions) {
		MembershipJudge membershipJudge = new MembershipJudge(new TargetMasterLookup(majors, regions));
		return new DefaultConditionJudge(membershipJudge, new ResidenceJudge(membershipJudge));
	}

	/** 판정은 criterion으로만 분기하므로 분류는 임의의 값이다. */
	static Condition condition(Criterion criterion) {
		return new Condition(CONDITION_ID, ConditionType.RESTRICTION, ConditionNecessity.REQUIRED, criterion, null);
	}

	private static ConditionJudgement unknown(UnknownReason reason) {
		return new ConditionJudgement(CONDITION_ID, Result.UNKNOWN, reason);
	}
}
