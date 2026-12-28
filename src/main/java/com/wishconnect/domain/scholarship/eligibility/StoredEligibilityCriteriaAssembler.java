package com.wishconnect.domain.scholarship.eligibility;

import com.wishconnect.domain.common.entity.School;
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
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.Target;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.TargetType;
import com.wishconnect.domain.scholarship.entity.ConditionNecessity;
import com.wishconnect.domain.scholarship.entity.ConditionOperator;
import com.wishconnect.domain.scholarship.entity.ConditionRef;
import com.wishconnect.domain.scholarship.entity.ConditionScope;
import com.wishconnect.domain.scholarship.entity.ConditionType;
import com.wishconnect.domain.scholarship.entity.CriterionStatus;
import com.wishconnect.domain.scholarship.entity.Scholarship;
import com.wishconnect.domain.scholarship.entity.ScholarshipCondition;
import com.wishconnect.domain.scholarship.entity.TargetSchoolScope;
import java.math.BigDecimal;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * 저장된 대상 학교와 조건을 계약 v1 형식으로 옮긴다.
 *
 * <p>단위를 저장하지 않던 때의 행은 {@link LegacyEligibilityCriteriaAssembler} 의 규칙을 그대로 쓰고,
 * 그런 행이 하나라도 있으면 공고 전체를 {@code UNVERIFIED} 로 둔다.
 *
 * <p>특정 학교 공고에는 그 학교 ID 의 필수 조건을 언제나 넣는다. 추천에서 {@code school_id} 로 다른 학교를
 * 막던 규칙이 없어지면 이 조건만이 학교 제한을 지킨다.
 *
 * <p>통합 공고는 관리자가 검수를 끝내고 모든 조건의 전형이 정해졌을 때만 전형별로 나눠 넘긴다.
 * 그 전에는 조건을 대조하지 않고 확인 필요로 둔다.
 */
@Component
public class StoredEligibilityCriteriaAssembler implements EligibilityCriteriaAssembler {

	static final String TARGET_SCHOOL_CONDITION_ID = "target-school";

	private static final Criterion UNSUPPORTED = new Manual(ManualReason.UNSUPPORTED_CONDITION);
	/** 학교 이름 말고 다른 요건이 없는지 볼 때 지우는 말. "학부생"·"대학원생"은 다른 요건이라 남긴다. */
	private static final Pattern SCHOOL_ONLY_FILLER = Pattern.compile(
			"본교|재학생|재학|재적|소속|학생|중인|또는|혹은|및|인|자|에|의|와|과|[^가-힣A-Za-z0-9]");

	private final LegacyEligibilityCriteriaAssembler legacy = new LegacyEligibilityCriteriaAssembler();

	/** 조건을 놓는 방식. */
	private enum Layout {
		/** 장학금이 하나인 공고. 모든 조건이 공통이다. */
		SINGLE,
		/** 관리자가 전형을 확정한 공고. 공통과 전형별로 나눈다. */
		SPLIT,
		/** 전형을 확정하지 않은 공고. 조건이 어느 장학금의 것인지 알 수 없어 대조하지 않는다. */
		UNSPLIT
	}

	@Override
	public EligibilityCriteria assemble(Scholarship scholarship, List<ScholarshipCondition> conditions) {
		Objects.requireNonNull(scholarship, "scholarship");
		if (!ConditionRoutes.isRouted(scholarship, conditions)) {
			return assemble(scholarship, conditions, Layout.SINGLE);
		}
		// 자동 추출은 통합 공고를 EXTRACTED 로 만들지 않는다. 이 상태는 관리자가 검수를 끝냈다는 뜻이다.
		if (scholarship.getEligibilityDataStatus() == DataStatus.EXTRACTED
				&& ConditionRoutes.problems(conditions).isEmpty()) {
			EligibilityCriteria split = assemble(scholarship, conditions, Layout.SPLIT);
			if (split.dataStatus() == DataStatus.EXTRACTED) {
				return split;
			}
		}
		return assemble(scholarship, conditions, Layout.UNSPLIT);
	}

	private EligibilityCriteria assemble(Scholarship scholarship, List<ScholarshipCondition> rows, Layout layout) {
		URI sourceUrl = sourceUrlOf(scholarship);
		List<Condition> common = new ArrayList<>();
		Map<Integer, List<Condition>> routes = new TreeMap<>();
		Condition targetSchool = targetSchoolCondition(scholarship, sourceUrl);
		if (targetSchool != null) {
			common.add(targetSchool);
		}
		boolean hasLegacyRow = false;
		for (int i = 0; i < rows.size(); i++) {
			ScholarshipCondition row = rows.get(i);
			String id = row.getId() == null ? "unsaved-" + i : row.getId().toString();
			boolean ofRoute = layout == Layout.SPLIT && row.getRouteScope() == ConditionScope.ROUTE;
			boolean repeatsSchool = repeatsTargetSchool(scholarship, row);
			if (repeatsSchool && !ofRoute) {
				continue;
			}
			if (row.getCriterionStatus() == null) {
				hasLegacyRow = true;
				Condition converted = legacy.assemble(scholarship, List.of(row)).commonConditions().get(0);
				common.add(new Condition(id, converted.type(), converted.necessity(), converted.criterion(),
						converted.evidence()));
				continue;
			}
			Criterion criterion;
			if (repeatsSchool && scholarship.getTargetSchools().size() == 1) {
				// 전형의 유일한 필수 조건일 수 있어 지우지 않고 대상 학교와 같은 조건으로 둔다.
				criterion = targetSchool.criterion();
			} else {
				criterion = layout == Layout.UNSPLIT || row.getCriterionStatus() == CriterionStatus.UNSUPPORTED
						? UNSUPPORTED : criterionOf(row);
			}
			(ofRoute ? routes.computeIfAbsent(row.getRouteNumber(), number -> new ArrayList<>()) : common)
					.add(new Condition(id, row.getConditionType(), ConditionRoutes.necessityOf(row), criterion,
							evidence(sourceUrl, row.getValueString())));
		}
		DataStatus status = hasLegacyRow ? DataStatus.UNVERIFIED
				: statusOf(scholarship, common, !routes.isEmpty(), layout);
		return new EligibilityCriteria(status, status == DataStatus.NO_RESTRICTIONS
				? evidence(sourceUrl, scholarship.getNoRestrictionsEvidence()) : null, common,
				applicationRoutes(rows, routes));
	}

	private static List<ApplicationRoute> applicationRoutes(List<ScholarshipCondition> rows,
			Map<Integer, List<Condition>> routes) {
		if (routes.isEmpty()) {
			return List.of();
		}
		Map<Integer, List<ScholarshipCondition>> rowsByNumber = ConditionRoutes.byNumber(rows);
		return routes.entrySet().stream().map(route -> new ApplicationRoute("route-" + route.getKey(),
				rowsByNumber.get(route.getKey()).get(0).getRouteName(), route.getValue())).toList();
	}

	/** 저장된 상태가 실제 데이터와 맞지 않으면 확인 필요로 낮춘다. 올리지는 않는다. */
	private static DataStatus statusOf(Scholarship scholarship, List<Condition> common, boolean hasRoutes,
			Layout layout) {
		DataStatus stored = scholarship.getEligibilityDataStatus();
		boolean hasRequired = hasRoutes || common.stream()
				.anyMatch(condition -> condition.necessity() == ConditionNecessity.REQUIRED);
		boolean schoolsMissing = scholarship.getTargetSchoolScope() == TargetSchoolScope.SPECIFIC
				&& scholarship.getTargetSchools().isEmpty();
		boolean consistent = layout != Layout.UNSPLIT && !schoolsMissing && switch (stored) {
			case UNVERIFIED, REVIEW_REQUIRED -> true;
			case EXTRACTED -> hasRequired && scholarship.getTargetSchoolScope() != TargetSchoolScope.UNKNOWN;
			case NO_RESTRICTIONS -> !hasRequired
					&& scholarship.getTargetSchoolScope() == TargetSchoolScope.NATIONWIDE
					&& scholarship.getNoRestrictionsEvidence() != null
					&& !scholarship.getNoRestrictionsEvidence().isBlank();
		};
		return consistent || stored == DataStatus.UNVERIFIED ? stored : DataStatus.REVIEW_REQUIRED;
	}

	/** 미확인과 전국은 조건을 만들지 않는다. 미확인은 {@link #statusOf} 가 확정을 막는다. */
	private static Condition targetSchoolCondition(Scholarship scholarship, URI sourceUrl) {
		TargetSchoolScope scope = scholarship.getTargetSchoolScope();
		if (scope != TargetSchoolScope.SPECIFIC && scope != TargetSchoolScope.PARTIAL) {
			return null;
		}
		List<Target> schools = scholarship.getTargetSchools().stream()
				.map(school -> new Target(TargetType.SCHOOL, school.getId().toString(), school.getName()))
				.toList();
		Criterion criterion = scope == TargetSchoolScope.PARTIAL || schools.isEmpty()
				? UNSUPPORTED : new Membership(MembershipOperator.INCLUDED, schools);
		return new Condition(TARGET_SCHOOL_CONDITION_ID, ConditionType.UNIVERSITY_TYPE,
				ConditionNecessity.REQUIRED, criterion, evidence(sourceUrl, scholarship.getTargetSchoolEvidence()));
	}

	/** "건국대학교 재학생"처럼 대상 학교 조건과 뜻이 같은 행. 두 번 넣으면 판정할 수 없는 조건이 하나 남는다. */
	private static boolean repeatsTargetSchool(Scholarship scholarship, ScholarshipCondition row) {
		if (row.getConditionType() != ConditionType.UNIVERSITY_TYPE || row.getValueString() == null
				|| scholarship.getTargetSchoolScope() != TargetSchoolScope.SPECIFIC
				|| scholarship.getTargetSchools().isEmpty()) {
			return false;
		}
		String rest = row.getValueString();
		for (School school : scholarship.getTargetSchools()) {
			rest = rest.replace(school.getName(), " ").replace(school.getName().replaceAll("학교$", ""), " ");
		}
		return SCHOOL_ONLY_FILLER.matcher(rest).replaceAll("").isEmpty();
	}

	/** 저장한 값만으로 자동 판정할 수 있는 조건인지. 관리자가 "자동 판정 가능"으로 저장할 때 검사한다. */
	public static boolean canJudge(ScholarshipCondition row) {
		return criterionOf(row) != UNSUPPORTED;
	}

	private static Criterion criterionOf(ScholarshipCondition row) {
		Criterion criterion = switch (row.getConditionType()) {
			case INCOME_CRITERIA, ACADEMIC_CRITERIA, GRADE_LEVEL -> numeric(row);
			case MAJOR_FIELD -> membership(MembershipOperator.INCLUDED, codes(row, TargetType.MAJOR_CATEGORY));
			case RESTRICTION -> membership(MembershipOperator.EXCLUDED, codes(row, TargetType.ENROLLMENT_STATUS));
			case SPECIFIC_QUALIFICATION -> membership(MembershipOperator.INCLUDED, ids(row, TargetType.FAMILY_TYPE));
			case FINANCIAL_AID_TYPE ->
					membership(MembershipOperator.INCLUDED, ids(row, TargetType.FINANCIAL_AID_TYPE));
			case REGION_RESIDENCY -> residence(row);
			default -> null;
		};
		return criterion == null ? UNSUPPORTED : criterion;
	}

	private static Criterion numeric(ScholarshipCondition row) {
		Metric metric = row.getMetric();
		Integer value = row.getValueInt();
		Integer max = row.getValueIntMax();
		ConditionOperator operator = row.getOperator();
		if (metric == null || value == null || operator == ConditionOperator.IN
				|| (operator == ConditionOperator.BETWEEN) != (max != null)) {
			return null;
		}
		if (metric == Metric.GRADE_YEAR) {
			return gradeYear(operator, value, max);
		}
		int scale = metric == Metric.GPA ? 2 : 0;
		return new Numeric(metric, new Comparison(Operator.valueOf(operator.name()),
				BigDecimal.valueOf(value, scale), max == null ? null : BigDecimal.valueOf(max, scale)),
				row.getAcademicPeriod(), row.getGpaScale());
	}

	/** 학기로 환산해 저장한 학년을 원문 단위로 되돌린다. 학년 경계와 맞지 않는 값은 판정하지 않는다. */
	private static Criterion gradeYear(ConditionOperator operator, int value, Integer max) {
		boolean startsYear = value % 2 == 1;
		return switch (operator) {
			case GTE -> startsYear ? years(Operator.GTE, (value + 1) / 2, null) : null;
			case LTE -> startsYear ? null : years(Operator.LTE, value / 2, null);
			case BETWEEN -> {
				if (!startsYear || max % 2 == 1 || max < value) {
					yield null;
				}
				int from = (value + 1) / 2;
				int to = max / 2;
				yield from == to ? years(Operator.EQ, from, null) : years(Operator.BETWEEN, from, to);
			}
			default -> null;
		};
	}

	private static Numeric years(Operator operator, int from, Integer to) {
		return new Numeric(Metric.GRADE_YEAR, new Comparison(operator, BigDecimal.valueOf(from),
				to == null ? null : BigDecimal.valueOf(to)), null, null);
	}

	private static Criterion residence(ScholarshipCondition row) {
		List<Target> regions = ids(row, TargetType.REGION);
		return regions.isEmpty() || row.getResidenceSubject() == null || row.getResidenceBasis() == null ? null
				: new Residence(row.getResidenceSubject(), row.getResidenceBasis(), regions,
						row.getResidenceMinMonths(), row.getResidenceSince());
	}

	private static Criterion membership(MembershipOperator operator, List<Target> targets) {
		return targets.isEmpty() ? null : new Membership(operator, targets);
	}

	private static List<Target> ids(ScholarshipCondition row, TargetType type) {
		return row.getRefs().stream().map(ConditionRef::getRefId).filter(Objects::nonNull)
				.map(id -> new Target(type, id.toString(), null)).toList();
	}

	private static List<Target> codes(ScholarshipCondition row, TargetType type) {
		return row.getRefs().stream().map(ConditionRef::getRefCode).filter(Objects::nonNull)
				.map(code -> new Target(type, code, null)).toList();
	}

	private static Evidence evidence(URI sourceUrl, String quote) {
		return quote == null || quote.isBlank() ? null : new Evidence(sourceUrl, quote);
	}

	/** 대학공지는 homepage_url 이 원문 주소다. 공공데이터는 기관 홈페이지라 출처로 쓰지 않는다. */
	private static URI sourceUrlOf(Scholarship scholarship) {
		if (scholarship.getPrimarySource() == null || !scholarship.getPrimarySource().startsWith("UNIV_")
				|| scholarship.getHomepageUrl() == null) {
			return null;
		}
		try {
			return URI.create(scholarship.getHomepageUrl().trim());
		} catch (IllegalArgumentException e) {
			return null;
		}
	}
}
