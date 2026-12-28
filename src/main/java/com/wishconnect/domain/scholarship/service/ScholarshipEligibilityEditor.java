package com.wishconnect.domain.scholarship.service;

import com.wishconnect.domain.common.entity.School;
import com.wishconnect.domain.common.repository.SchoolRepository;
import com.wishconnect.domain.scholarship.dto.AdminScholarshipDetailResponse.EligibilityStatusData;
import com.wishconnect.domain.scholarship.dto.AdminScholarshipDetailResponse.TargetSchoolData;
import com.wishconnect.domain.scholarship.dto.ConditionCriterionData;
import com.wishconnect.domain.scholarship.dto.ConditionFieldErrorResponse;
import com.wishconnect.domain.scholarship.dto.ConditionRouteData;
import com.wishconnect.domain.scholarship.dto.EligibilityReviewBlockedResponse;
import com.wishconnect.domain.scholarship.dto.ScholarshipManualFullRequest;
import com.wishconnect.domain.scholarship.eligibility.ConditionRoutes;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.DataStatus;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.Metric;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteriaAssembler;
import com.wishconnect.domain.scholarship.eligibility.StoredEligibilityCriteriaAssembler;
import com.wishconnect.domain.scholarship.entity.ConditionNecessity;
import com.wishconnect.domain.scholarship.entity.ConditionOperator;
import com.wishconnect.domain.scholarship.entity.ConditionRef;
import com.wishconnect.domain.scholarship.entity.ConditionScope;
import com.wishconnect.domain.scholarship.entity.ConditionType;
import com.wishconnect.domain.scholarship.entity.CriterionStatus;
import com.wishconnect.domain.scholarship.entity.Scholarship;
import com.wishconnect.domain.scholarship.entity.ScholarshipCondition;
import com.wishconnect.domain.scholarship.entity.TargetSchoolScope;
import com.wishconnect.domain.scholarship.util.ConditionValueUnits;
import com.wishconnect.domain.scholarship.util.ScholarshipAnomalies;
import com.wishconnect.global.exception.CustomDetailException;
import com.wishconnect.global.exception.CustomException;
import com.wishconnect.global.exception.ErrorCode;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * 관리자가 고친 대상 학교·조건 단위를 반영하고 잠금과 자격 데이터 상태를 정한다.
 *
 * <p>단순 저장과 검수 완료를 구분한다. 완료를 고르지 않고 내용만 바꾸면 확정 상태를 잃고,
 * 완료는 계약 문서의 확정 요건을 채울 때만 된다.
 */
@Component
@RequiredArgsConstructor
public class ScholarshipEligibilityEditor {

	private final SchoolRepository schoolRepository;
	private final EligibilityCriteriaAssembler assembler;

	/** 단위를 뺀 조건의 내용. 옛 요청·옛 기록의 조건이 지금 조건과 같은 것인지 볼 때 쓴다. */
	private record Content(ConditionType type, ConditionOperator operator, ConditionNecessity necessity,
			Integer value, Integer max, String text, Set<ConditionRef> refs) {

		static Content of(ScholarshipCondition row) {
			return new Content(row.getConditionType(), row.getOperator(), row.getNecessity(), row.getValueInt(),
					row.getValueIntMax(), row.getValueString() == null ? "" : row.getValueString().trim(),
					Set.copyOf(row.getRefs()));
		}
	}

	private record Row(Content content, ConditionCriterionData criterion, ConditionRouteData route) {
		static Row of(ScholarshipCondition row) {
			return new Row(Content.of(row), ConditionCriterionData.of(row), ConditionRouteData.of(row));
		}
	}

	/** 고치기 전 자격 정보. 조건을 지우기 전에 만들어야 한다. */
	public static final class Before {
		private final List<Row> rows;
		/** 아직 새 행과 짝짓지 않은 옛 행. 내용이 같은 조건이 둘이면 하나씩 이어 준다. */
		private final List<Row> unmatched;
		private final TargetSchoolData targetSchool;

		private Before(List<Row> rows, TargetSchoolData targetSchool) {
			this.rows = rows;
			this.unmatched = new ArrayList<>(rows);
			this.targetSchool = targetSchool;
		}
	}

	public Before before(Scholarship scholarship, List<ScholarshipCondition> conditions) {
		return new Before(conditions.stream().map(Row::of).toList(), TargetSchoolData.of(scholarship));
	}

	/**
	 * 조건 한 줄의 단위·비교 기준과 전형을 채운다.
	 *
	 * @param criterion null 이면 단위를 모르는 요청이라 내용이 같은 옛 조건의 값을 이어받는다. 없으면 단위 미확인
	 * @param route     null 이면 전형을 모르는 요청이라 같은 방식으로 이어받는다. 없으면 전형 미확인
	 */
	public void applyCriterion(ScholarshipCondition condition, ConditionCriterionData criterion,
			ConditionRouteData route, Before before, int index, boolean allLabelsResolved) {
		Content content = Content.of(condition);
		Row same = take(before, content, criterion, route);
		// 단위와 전형 중 하나만 고친 요청이면 생략한 쪽은 내용이 같은 옛 조건에서 이어받는다.
		Row inherited = same != null || (criterion != null && route != null) ? same : take(before, content, null, null);
		ConditionRouteData newRoute = route != null ? route
				: inherited != null ? inherited.route() : ConditionRouteData.UNKNOWN;
		if (same == null) {
			validate(newRoute, index);
		}
		condition.applyRoute(newRoute.scope(), newRoute.number(), newRoute.name());
		write(condition, criterion != null ? criterion
				: inherited != null ? inherited.criterion() : ConditionCriterionData.UNKNOWN);
		// 바꾸지 않은 조건은 다시 검사하지 않는다. 다른 칸만 고친 저장이 막히면 안 된다.
		if (same == null && criterion != null) {
			validate(condition, criterion, index, allLabelsResolved);
		}
	}

	/** 아직 짝짓지 않은 옛 행 가운데 같은 것을 하나 꺼낸다. null 인 기준은 비교하지 않는다. */
	private static Row take(Before before, Content content, ConditionCriterionData criterion,
			ConditionRouteData route) {
		for (Row row : before.unmatched) {
			if (row.content().equals(content) && (criterion == null || criterion.equals(row.criterion()))
					&& (route == null || route.equals(row.route()))) {
				before.unmatched.remove(row);
				return row;
			}
		}
		return null;
	}

	/** 감사 기록의 값을 검사 없이 되살린다. 단위나 전형이 없던 옛 기록이면 내용이 같은 지금 조건의 값을 쓴다. */
	public void restoreCriterion(ScholarshipCondition condition, ConditionCriterionData criterion,
			ConditionRouteData route, Before before) {
		Row same = criterion != null && route != null ? null : take(before, Content.of(condition), criterion, route);
		if (same == null && (criterion == null || route == null)) {
			same = take(before, Content.of(condition), null, null);
		}
		ConditionRouteData restored = route != null ? route : same != null ? same.route() : ConditionRouteData.UNKNOWN;
		condition.applyRoute(restored.scope(), restored.number(), restored.name());
		write(condition, criterion != null ? criterion
				: same != null ? same.criterion() : ConditionCriterionData.UNKNOWN);
	}

	private static void write(ScholarshipCondition condition, ConditionCriterionData value) {
		if (value.status() != null && condition.getValueInt() != null && value.metric() == null) {
			// DB 제약과 같은 규칙. 단위 없는 수치는 단위 미확인으로만 저장할 수 있다.
			return;
		}
		if (value.metric() != null || value.academicPeriod() != null || value.gpaScale() != null) {
			condition.applyNumeric(value.status(), value.metric(), condition.getOperator(), condition.getValueInt(),
					condition.getValueIntMax(), value.academicPeriod(), value.gpaScale());
		}
		condition.applyResidence(value.status(), value.residenceSubject(), value.residenceBasis(),
				value.residenceMinMonths(), value.residenceSince());
	}

	private static void validate(ScholarshipCondition condition, ConditionCriterionData value, int index,
			boolean allLabelsResolved) {
		ConditionType type = condition.getConditionType();
		Metric metric = value.metric();
		if (value.status() == null) {
			if (!value.equals(ConditionCriterionData.UNKNOWN)) {
				throw invalid(index, "status", "자동 판정 가능 여부를 고르세요.");
			}
			return;
		}
		if (metric != null && !ConditionValueUnits.metricsOf(type).contains(metric)) {
			throw invalid(index, "metric", "조건 유형에 맞지 않는 단위입니다.");
		}
		if (condition.getValueInt() != null && metric == null) {
			throw invalid(index, "metric", "수치의 단위를 고르세요.");
		}
		if (value.academicPeriod() != null && type != ConditionType.ACADEMIC_CRITERIA) {
			throw invalid(index, "academicPeriod", "기준 학기는 성적 조건에만 넣을 수 있습니다.");
		}
		if (value.gpaScale() != null && metric != Metric.GPA) {
			throw invalid(index, "gpaScale", "만점은 평점 조건에만 넣을 수 있습니다.");
		}
		if (value.gpaScale() != null && condition.getValueInt() != null
				&& BigDecimal.valueOf(condition.getValueInt(), 2).compareTo(value.gpaScale()) > 0) {
			throw invalid(index, "gpaScale", "평점 기준이 만점보다 큽니다.");
		}
		boolean residence = value.residenceSubject() != null || value.residenceBasis() != null
				|| value.residenceMinMonths() != null || value.residenceSince() != null;
		if (residence && type != ConditionType.REGION_RESIDENCY) {
			throw invalid(index, "residenceSubject", "거주 기준은 거주 지역 조건에만 넣을 수 있습니다.");
		}
		if (value.status() == CriterionStatus.STRUCTURED) {
			if (!allLabelsResolved) {
				throw invalid(index, "refLabels", "찾지 못한 참조 이름이 있습니다. 이름을 고치거나 자동 판정 불가로 표시하세요.");
			}
			if (!StoredEligibilityCriteriaAssembler.canJudge(condition)) {
				throw invalid(index, "status", judgeHint(type));
			}
		}
	}

	private static void validate(ConditionRouteData route, int index) {
		if (route.scope() != ConditionScope.ROUTE) {
			if (route.number() != null || route.name() != null) {
				throw invalid(index, "routeScope", "전형 번호와 이름은 전형별 조건에만 넣을 수 있습니다.");
			}
			return;
		}
		if (route.number() == null || route.number() < 1) {
			throw invalid(index, "routeNumber", "전형 번호를 1 이상으로 넣으세요.");
		}
		if (route.name() == null || route.name().length() > ConditionRouteData.MAX_NAME_LENGTH) {
			throw invalid(index, "routeName", "원문에 적힌 전형 이름을 200자 이내로 넣으세요.");
		}
	}

	/** 번호가 같으면 같은 전형이다. 이름이 다르면 어느 쪽이 맞는지 알 수 없다. */
	private static void validateRouteNames(List<ScholarshipCondition> conditions) {
		Map<Integer, String> names = new HashMap<>();
		for (int i = 0; i < conditions.size(); i++) {
			ScholarshipCondition condition = conditions.get(i);
			if (condition.getRouteScope() == ConditionScope.ROUTE) {
				String first = names.putIfAbsent(condition.getRouteNumber(), condition.getRouteName());
				if (first != null && !first.equals(condition.getRouteName())) {
					throw invalid(i, "routeName", "전형 " + condition.getRouteNumber() + "의 이름이 '" + first
							+ "'인 조건이 있습니다. 같은 번호에는 같은 이름을 넣으세요.");
				}
			}
		}
	}

	private static String judgeHint(ConditionType type) {
		return switch (type) {
			case INCOME_CRITERIA, ACADEMIC_CRITERIA, GRADE_LEVEL ->
					"자동 판정하려면 숫자, 단위, 비교 방식이 맞아야 합니다. 범위는 최대값도 넣으세요.";
			case REGION_RESIDENCY -> "자동 판정하려면 지역, 거주 주체, 거주 기준이 모두 있어야 합니다.";
			case MAJOR_FIELD, RESTRICTION, SPECIFIC_QUALIFICATION, FINANCIAL_AID_TYPE ->
					"자동 판정하려면 참조 이름이 하나 이상 있어야 합니다.";
			default -> "자동 판정을 지원하지 않는 유형입니다. 자동 판정 불가로 표시하세요.";
		};
	}

	private static CustomDetailException invalid(int index, String field, String reason) {
		return new CustomDetailException(ErrorCode.CONDITION_CRITERION_INVALID,
				new ConditionFieldErrorResponse(index, field, reason));
	}

	/** 저장한 조건을 기준으로 대상 학교·잠금·상태를 정한다. */
	public void apply(Scholarship scholarship, ScholarshipManualFullRequest.Eligibility input, Before before,
			List<ScholarshipCondition> saved) {
		validateRouteNames(saved);
		boolean completed = input != null && Boolean.TRUE.equals(input.reviewCompleted());
		Boolean locked = input == null ? null : input.locked();
		if (completed && Boolean.FALSE.equals(locked)) {
			throw new CustomException(ErrorCode.INVALID_INPUT);
		}
		if (input != null && input.targetSchoolScope() != null) {
			changeTargetSchools(scholarship, input.targetSchoolScope(), input.targetSchoolIds(),
					input.targetSchoolEvidence(), true);
		}
		if (completed) {
			complete(scholarship, saved, input.noRestrictionsEvidence());
			scholarship.changeEligibilityLocked(true);
			return;
		}
		if (Boolean.FALSE.equals(locked)) {
			// 값은 다음 수집이 덮을 때까지 남긴다. 확정 상태로 두면 공공데이터 동기화가 덮지 않는다.
			scholarship.changeEligibilityLocked(false);
			scholarship.changeEligibilityDataStatus(DataStatus.UNVERIFIED, null);
			return;
		}
		settle(scholarship, before, saved, locked);
	}

	/**
	 * 감사 기록으로 되돌린다. 고르지 않았거나 기록에 없는 항목은 null 이고 지금 값을 유지한다.
	 */
	public void restore(Scholarship scholarship, TargetSchoolData targetSchool, EligibilityStatusData status,
			Boolean locked, Before before, List<ScholarshipCondition> current) {
		if (targetSchool != null) {
			changeTargetSchools(scholarship, targetSchool.scope(),
					targetSchool.schools().stream().map(school -> school.id()).toList(), targetSchool.evidence(), false);
		}
		settle(scholarship, before, current, locked);
		if (status != null) {
			scholarship.changeEligibilityDataStatus(status.dataStatus(), status.noRestrictionsEvidence());
			lowerWhenInconsistent(scholarship, current);
		}
	}

	/** 내용이 바뀌었으면 잠그고, 확정돼 있던 상태는 다시 확인받게 한다. */
	private void settle(Scholarship scholarship, Before before, List<ScholarshipCondition> saved, Boolean locked) {
		boolean changed = !before.targetSchool.equals(TargetSchoolData.of(scholarship))
				|| !sameRows(before.rows, saved.stream().map(Row::of).toList());
		if (locked != null) {
			scholarship.changeEligibilityLocked(locked);
		} else if (changed) {
			scholarship.changeEligibilityLocked(true);
		}
		if (changed && ScholarshipAnomalies.REVIEWED_STATUSES.contains(scholarship.getEligibilityDataStatus())) {
			scholarship.changeEligibilityDataStatus(DataStatus.REVIEW_REQUIRED, null);
		}
		lowerWhenInconsistent(scholarship, saved);
	}

	private static boolean sameRows(List<Row> before, List<Row> after) {
		List<Row> rest = new ArrayList<>(before);
		return before.size() == after.size() && after.stream().allMatch(rest::remove);
	}

	/** 목록·재점검이 저장된 상태로 건수를 세므로, 판정기가 보는 상태와 어긋나지 않게 한다. */
	private void lowerWhenInconsistent(Scholarship scholarship, List<ScholarshipCondition> conditions) {
		DataStatus effective = assembler.assemble(scholarship, conditions).dataStatus();
		if (effective != scholarship.getEligibilityDataStatus()) {
			scholarship.changeEligibilityDataStatus(effective, scholarship.getNoRestrictionsEvidence());
		}
	}

	private void complete(Scholarship scholarship, List<ScholarshipCondition> conditions, String noRestrictions) {
		List<String> reasons = new ArrayList<>();
		TargetSchoolScope scope = scholarship.getTargetSchoolScope();
		boolean routed = ConditionRoutes.isRouted(scholarship, conditions);
		if (routed) {
			reasons.addAll(ConditionRoutes.problems(conditions));
		}
		if (scope == TargetSchoolScope.UNKNOWN) {
			reasons.add("대상 학교를 지정하세요.");
		}
		if ((scope == TargetSchoolScope.PARTIAL || scope == TargetSchoolScope.NATIONWIDE)
				&& !StringUtils.hasText(scholarship.getTargetSchoolEvidence())) {
			reasons.add("일부 대학과 전국 대학은 근거 문장이 필요합니다.");
		}
		if (conditions.stream().anyMatch(condition -> condition.getCriterionStatus() == null)) {
			reasons.add("단위 미확인 조건이 있습니다. 단위를 고르거나 자동 판정 불가로 표시하세요.");
		}
		EligibilityCriteria criteria = assembler.assemble(scholarship, conditions);
		boolean hasRequired = routed || criteria.commonConditions().stream()
				.anyMatch(condition -> condition.necessity() == ConditionNecessity.REQUIRED);
		if (!hasRequired && scope == TargetSchoolScope.NATIONWIDE && !StringUtils.hasText(noRestrictions)) {
			reasons.add("필수 조건이 없습니다. 자격 제한이 없다고 적힌 근거 문장을 넣거나 필수 조건을 추가하세요.");
		}
		if (reasons.isEmpty()) {
			DataStatus target = hasRequired ? DataStatus.EXTRACTED : DataStatus.NO_RESTRICTIONS;
			scholarship.changeEligibilityDataStatus(target, trim(noRestrictions));
			if (assembler.assemble(scholarship, conditions).dataStatus() != target) {
				reasons.add("대상 학교와 조건이 확정 요건을 채우지 못했습니다.");
			}
		}
		if (!reasons.isEmpty()) {
			throw new CustomDetailException(ErrorCode.ELIGIBILITY_REVIEW_BLOCKED,
					new EligibilityReviewBlockedResponse(reasons));
		}
	}

	private void changeTargetSchools(Scholarship scholarship, TargetSchoolScope scope, Collection<Long> ids,
			String evidence, boolean requireAll) {
		Set<Long> wanted = ids == null ? Set.of() : ids.stream().filter(Objects::nonNull)
				.collect(Collectors.toCollection(LinkedHashSet::new));
		List<School> schools = scope != TargetSchoolScope.SPECIFIC || wanted.isEmpty()
				? List.of() : schoolRepository.findAllById(wanted);
		boolean missing = requireAll && new HashSet<>(schools).size() != wanted.size();
		if (scope == TargetSchoolScope.SPECIFIC && (schools.isEmpty() || missing)) {
			throw new CustomException(ErrorCode.TARGET_SCHOOL_INVALID);
		}
		scholarship.changeTargetSchools(scope, schools, trim(evidence));
	}

	private static String trim(String value) {
		return StringUtils.hasText(value) ? value.trim() : null;
	}
}
