package com.wishconnect.domain.scholarship.service;

import com.wishconnect.domain.scholarship.eligibility.EligibilityAssessment;
import com.wishconnect.domain.scholarship.eligibility.EligibilityAssessment.JudgedCondition;
import com.wishconnect.domain.scholarship.eligibility.EligibilityDecision.Result;
import com.wishconnect.domain.scholarship.eligibility.EligibilityDecision.Status;
import com.wishconnect.domain.scholarship.entity.ConditionNecessity;
import com.wishconnect.domain.scholarship.entity.ConditionType;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * 미충족 공고 중 <b>나와 상관없는 공고</b>를 걷어낸다. 자격은 판정하지 않는다.
 *
 * <p>다른 학교·다른 지역 전용 공고는 "조건이 아쉬운 공고"가 아니라 애초에 대상이 아니라서
 * 조건 미충족 목록에도 올리지 않는다. 우대 조건이나 공고를 낸 학교({@code school_id})는
 * 지원 대상을 뜻하지 않으므로 보지 않는다.
 */
@Component
public class ScholarshipEligibilityGate {

	/** 미충족이 확정됐고, 지원할 수 있는 모든 길이 다른 학교·지역 전용이면 false. */
	public boolean belongsTo(EligibilityAssessment assessment) {
		if (assessment.status() != Status.INELIGIBLE) {
			return true;
		}
		List<JudgedCondition> blocking = assessment.judgedConditions().stream()
				.filter(ScholarshipEligibilityGate::isOtherSchoolOrRegion)
				.toList();
		if (blocking.stream().anyMatch(judged -> judged.route() == null)) {
			return false;
		}
		List<String> blockedRoutes = blocking.stream().map(judged -> judged.route().routeId()).toList();
		return assessment.criteria().routes().isEmpty() || !assessment.criteria().routes().stream()
				.allMatch(route -> blockedRoutes.contains(route.routeId()));
	}

	private static boolean isOtherSchoolOrRegion(JudgedCondition judged) {
		ConditionType type = judged.condition().type();
		return judged.condition().necessity() != ConditionNecessity.PREFERRED
				&& (type == ConditionType.UNIVERSITY_TYPE || type == ConditionType.REGION_RESIDENCY)
				&& judged.judgement().result() == Result.MISMATCH;
	}
}
