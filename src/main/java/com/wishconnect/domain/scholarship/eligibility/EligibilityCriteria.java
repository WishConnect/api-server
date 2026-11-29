package com.wishconnect.domain.scholarship.eligibility;

import com.wishconnect.domain.scholarship.entity.ConditionNecessity;
import com.wishconnect.domain.scholarship.entity.ConditionType;
import java.math.BigDecimal;
import java.net.URI;
import java.time.LocalDate;
import java.util.List;

/** 원문에서 추출한 공고별 자격 조건. V1의 표현 및 판정 규칙은 docs/scholarship-eligibility-v1.md에 정의한다. */
public record EligibilityCriteria(
		DataStatus dataStatus,
		Evidence noRestrictionsEvidence,
		List<Condition> commonConditions,
		List<ApplicationRoute> routes
) {
	public EligibilityCriteria {
		commonConditions = List.copyOf(commonConditions);
		routes = List.copyOf(routes);
	}

	public enum DataStatus {
		UNVERIFIED, EXTRACTED, NO_RESTRICTIONS, REVIEW_REQUIRED
	}

	public record ApplicationRoute(String routeId, String heading, List<Condition> conditions) {
		public ApplicationRoute {
			conditions = List.copyOf(conditions);
		}
	}

	public record Condition(
			String conditionId,
			ConditionType type,
			ConditionNecessity necessity,
			Criterion criterion,
			Evidence evidence
	) { }

	public record Evidence(URI sourceUrl, String quote) { }

	public sealed interface Criterion permits Numeric, Membership, Residence, Manual { }

	/** 수치는 공고의 단위를 보존한다. 평점은 3.50처럼 소수 그대로 전달한다. */
	public record Numeric(
			Metric metric,
			Comparison comparison,
			AcademicPeriod academicPeriod,
			BigDecimal gpaScale
	) implements Criterion { }

	public enum Metric {
		GPA, EARNED_CREDITS, PERCENTILE, GRADE_YEAR, SEMESTER, INCOME_BRACKET
	}

	public enum AcademicPeriod {
		PREVIOUS_SEMESTER, CUMULATIVE
	}

	/** BETWEEN의 양 끝은 포함한다. 다른 연산자에서 upperBound는 null이다. */
	public record Comparison(Operator operator, BigDecimal value, BigDecimal upperBound) { }

	public enum Operator {
		EQ, GTE, GT, LTE, LT, BETWEEN
	}

	/** 목록 중 하나가 일치하면 INCLUDED는 충족, EXCLUDED는 불충족이다. */
	public record Membership(MembershipOperator operator, List<Target> targets) implements Criterion {
		public Membership {
			targets = List.copyOf(targets);
		}
	}

	public enum MembershipOperator {
		INCLUDED, EXCLUDED
	}

	public record Target(TargetType type, String key, String sourceLabel) { }

	public enum TargetType {
		SCHOOL, FACULTY, MAJOR, MAJOR_CATEGORY, REGION, ENROLLMENT_STATUS, FAMILY_TYPE, FINANCIAL_AID_TYPE
	}

	/** 거주 주체·기준·기간은 같은 사람에게 적용한다. minMonths는 연속 거주 개월 수다. */
	public record Residence(
			ResidenceSubject subject,
			ResidenceBasis basis,
			List<Target> regions,
			Integer minMonths,
			LocalDate continuousSince
	) implements Criterion {
		public Residence {
			regions = List.copyOf(regions);
		}
	}

	public enum ResidenceSubject {
		APPLICANT, GUARDIAN
	}

	public enum ResidenceBasis {
		REGISTERED_ADDRESS, RESIDENCE, ORIGIN
	}

	/** 자동 대조가 불가능한 조건도 원문과 필수·우대 구분을 보존한다. */
	public record Manual(ManualReason reason) implements Criterion { }

	public enum ManualReason {
		SOURCE_UNVERIFIED, UNSUPPORTED_CONDITION
	}
}
