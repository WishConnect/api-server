package com.wishconnect.domain.scholarship.eligibility;

import com.wishconnect.domain.common.entity.Region;
import com.wishconnect.domain.common.entity.School;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.AcademicPeriod;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.ApplicationRoute;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.Comparison;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.Condition;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.Criterion;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.DataStatus;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.Evidence;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.Manual;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.ManualReason;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.Membership;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.MembershipOperator;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.Metric;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.Numeric;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.Operator;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.Residence;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.ResidenceBasis;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.ResidenceSubject;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.Target;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.TargetType;
import com.wishconnect.domain.scholarship.entity.ConditionNecessity;
import com.wishconnect.domain.scholarship.entity.ConditionType;
import java.math.BigDecimal;
import java.net.URI;
import java.util.List;

/** 원문 검수가 끝난 공고의 자격 데이터. 저장 방식이 정해지기 전에도 화면 판정을 검증하려고 직접 만든다. */
final class VerifiedCriteria {

	private static final URI SOURCE = URI.create("https://example.com/notice/1");

	private VerifiedCriteria() {
	}

	static EligibilityCriteria extracted(Condition... conditions) {
		return new EligibilityCriteria(DataStatus.EXTRACTED, null, List.of(conditions), List.of());
	}

	static EligibilityCriteria withRoutes(List<Condition> common, ApplicationRoute... routes) {
		return new EligibilityCriteria(DataStatus.EXTRACTED, null, common, List.of(routes));
	}

	static EligibilityCriteria noRestrictions() {
		return new EligibilityCriteria(DataStatus.NO_RESTRICTIONS,
				new Evidence(SOURCE, "지원 자격 제한 없음"), List.of(), List.of());
	}

	static ApplicationRoute route(String id, Condition... conditions) {
		return new ApplicationRoute(id, "전형 " + id, List.of(conditions));
	}

	static Condition school(String id, ConditionNecessity necessity, School school) {
		return condition(id, ConditionType.UNIVERSITY_TYPE, necessity, new Membership(MembershipOperator.INCLUDED,
				List.of(new Target(TargetType.SCHOOL, school.getId().toString(), school.getName()))),
				school.getName() + " 재학생");
	}

	static Condition residence(String id, ConditionNecessity necessity, Region region) {
		return condition(id, ConditionType.REGION_RESIDENCY, necessity, new Residence(ResidenceSubject.APPLICANT,
				ResidenceBasis.RESIDENCE,
				List.of(new Target(TargetType.REGION, region.getId().toString(), region.getName())), null, null),
				region.getName() + " 거주자");
	}

	/** 평점 3.0 이상. 공고에 기준 학기나 만점이 없으면 null 로 둔다. */
	static Condition gpa(String id, AcademicPeriod period, String scale) {
		return condition(id, ConditionType.ACADEMIC_CRITERIA, ConditionNecessity.REQUIRED, new Numeric(Metric.GPA,
				new Comparison(Operator.GTE, new BigDecimal("3.0"), null), period,
				scale == null ? null : new BigDecimal(scale)), "평점 3.0 이상");
	}

	static Condition gradeAtLeast(String id, int year) {
		return condition(id, ConditionType.GRADE_LEVEL, ConditionNecessity.REQUIRED, new Numeric(Metric.GRADE_YEAR,
				new Comparison(Operator.GTE, BigDecimal.valueOf(year), null), null, null), year + "학년 이상");
	}

	static Condition incomeAtMost(String id, int bracket) {
		return condition(id, ConditionType.INCOME_CRITERIA, ConditionNecessity.REQUIRED, new Numeric(
				Metric.INCOME_BRACKET, new Comparison(Operator.LTE, BigDecimal.valueOf(bracket), null), null, null),
				bracket + "구간 이하");
	}

	/** 지원 성격. 계약에 따라 언제나 우대다. */
	static Condition financialAid(String id, long interestId) {
		return condition(id, ConditionType.FINANCIAL_AID_TYPE, ConditionNecessity.PREFERRED,
				new Membership(MembershipOperator.INCLUDED, List.of(new Target(TargetType.FINANCIAL_AID_TYPE,
						Long.toString(interestId), "등록금 지원"))), "등록금 지원");
	}

	static Condition manual(String id, ConditionType type) {
		return condition(id, type, ConditionNecessity.REQUIRED,
				new Manual(ManualReason.UNSUPPORTED_CONDITION), "자동으로 확인할 수 없는 조건");
	}

	static Condition condition(String id, ConditionType type, ConditionNecessity necessity,
			Criterion criterion, String quote) {
		return new Condition(id, type, necessity, criterion, new Evidence(SOURCE, quote));
	}
}
