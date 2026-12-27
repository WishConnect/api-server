package com.wishconnect.domain.scholarship.eligibility;

import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.Condition;
import com.wishconnect.domain.scholarship.eligibility.EligibilityDecision.ConditionJudgement;
import com.wishconnect.domain.scholarship.util.MatchProfile;

/** 조건 하나를 사용자 프로필과 대조한다. 필수·우대 여부는 결과에 영향을 주지 않는다. */
public interface ConditionJudge {

	/**
	 * 충족·불충족을 입증할 수 없으면 사유와 함께 UNKNOWN 을 돌려준다.
	 * 반환값의 {@code conditionId} 는 입력 조건과 같다.
	 *
	 * <p>거주 기간처럼 판정 시점이 필요한 조건은 구현체가 {@link java.time.Clock} 을 주입받아 처리한다.
	 */
	ConditionJudgement judge(Condition condition, MatchProfile profile);
}
