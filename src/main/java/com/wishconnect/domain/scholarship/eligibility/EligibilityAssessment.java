package com.wishconnect.domain.scholarship.eligibility;

import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.ApplicationRoute;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.Condition;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.DataStatus;
import com.wishconnect.domain.scholarship.eligibility.EligibilityDecision.ConditionJudgement;
import com.wishconnect.domain.scholarship.eligibility.EligibilityDecision.Status;
import com.wishconnect.domain.scholarship.entity.ScholarshipCondition;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 공고 한 건의 자격 스냅샷과 그 스냅샷으로 낸 판정. 모든 화면이 이 결과를 쓴다.
 *
 * @param rows 스냅샷을 만든 저장 행. 점수 계산이 원본 행을 읽는다
 */
public record EligibilityAssessment(EligibilityCriteria criteria, EligibilityDecision decision,
		List<ScholarshipCondition> rows) {

	/** 조건과 그 판정. 공통 조건이면 {@code route} 가 null 이다. */
	public record JudgedCondition(ApplicationRoute route, Condition condition, ConditionJudgement judgement) { }

	/** 개인 판정을 하지 않은 경우(비로그인·온보딩 미완료) null. */
	public Status status() {
		return decision.eligibilityStatus();
	}

	/** 원문을 확인한 자격인지. 아니면 조건 일치를 추천 근거로 내세우지 않는다. */
	public boolean sourceVerified() {
		return criteria.dataStatus() == DataStatus.EXTRACTED || criteria.dataStatus() == DataStatus.NO_RESTRICTIONS;
	}

	public List<JudgedCondition> judgedConditions() {
		Map<String, ConditionJudgement> byId = decision.conditionJudgements().stream()
				.collect(Collectors.toMap(ConditionJudgement::conditionId, Function.identity(), (a, b) -> a));
		List<JudgedCondition> judged = new ArrayList<>();
		criteria.commonConditions().forEach(condition ->
				judged.add(new JudgedCondition(null, condition, byId.get(condition.conditionId()))));
		criteria.routes().forEach(route -> route.conditions().forEach(condition ->
				judged.add(new JudgedCondition(route, condition, byId.get(condition.conditionId())))));
		return List.copyOf(judged);
	}
}
