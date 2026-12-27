package com.wishconnect.domain.scholarship.eligibility;

import com.wishconnect.domain.scholarship.entity.Scholarship;
import com.wishconnect.domain.scholarship.entity.ScholarshipCondition;
import java.util.List;

/** 저장된 공고와 조건 행을 판정에 쓰는 자격 스냅샷으로 바꾼다. */
public interface EligibilityCriteriaAssembler {

	/**
	 * 조건은 빠뜨리지 않고 모두 옮긴다. 해석할 수 없는 조건은 {@link EligibilityCriteria.Manual} 로 남긴다.
	 *
	 * <p>{@code conditionId} 는 반환한 스냅샷 안에서 유일하다. 학교 연결({@code scholarship.school})은
	 * 공고를 낸 학교이므로 이 값만으로 대상 학교 조건을 만들지 않는다.
	 *
	 * @param conditions 이 공고에 속한 조건 전체. 조건이 없으면 빈 목록
	 */
	EligibilityCriteria assemble(Scholarship scholarship, List<ScholarshipCondition> conditions);
}
