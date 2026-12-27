package com.wishconnect.domain.scholarship.eligibility;

import com.wishconnect.domain.scholarship.eligibility.EligibilityDecision.ConditionJudgement;
import java.util.List;

/** 조건별 판정을 모아 공고의 최종 자격 상태를 정한다. 우대 조건은 최종 상태에 반영하지 않는다. */
public interface EligibilityEvaluator {

	/**
	 * @param criteria   판정에 쓴 자격 스냅샷
	 * @param judgements 같은 스냅샷의 조건별 판정. 빠진 조건은 확인 필요로 본다
	 */
	EligibilityDecision evaluate(EligibilityCriteria criteria, List<ConditionJudgement> judgements);
}
