package com.wishconnect.domain.scholarship.util;

import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.Metric;
import com.wishconnect.domain.scholarship.entity.ConditionOperator;
import com.wishconnect.domain.scholarship.entity.ConditionType;
import com.wishconnect.global.exception.CustomException;
import com.wishconnect.global.exception.ErrorCode;
import java.math.BigDecimal;
import java.util.Map;
import java.util.Set;

/**
 * 사람이 적은 수치("평점 3.5", "2학년")를 저장 규약의 정수로 바꾼다.
 * 규약은 {@link ConditionCriterionParser} 와 같다: 평점은 100배, N학년은 2N-1 ~ 2N학기.
 */
public final class ConditionValueUnits {

	private static final Map<String, Metric> NAMES = Map.of("평점", Metric.GPA, "이수학점", Metric.EARNED_CREDITS,
			"백분위", Metric.PERCENTILE, "학년", Metric.GRADE_YEAR, "학기", Metric.SEMESTER,
			"지원구간", Metric.INCOME_BRACKET);

	public record Stored(Metric metric, ConditionOperator operator, Integer value, Integer max) { }

	private ConditionValueUnits() {
	}

	/** 조건 유형에 쓸 수 있는 단위. 수치로 판정하지 않는 유형은 비어 있다. */
	public static Set<Metric> metricsOf(ConditionType type) {
		return switch (type) {
			case INCOME_CRITERIA -> Set.of(Metric.INCOME_BRACKET);
			case ACADEMIC_CRITERIA -> Set.of(Metric.GPA, Metric.EARNED_CREDITS, Metric.PERCENTILE);
			case GRADE_LEVEL -> Set.of(Metric.GRADE_YEAR, Metric.SEMESTER);
			default -> Set.of();
		};
	}

	/** @param unit 한글 단위 이름 또는 {@link Metric} 이름 */
	public static Stored toStored(ConditionType type, String unit, ConditionOperator operator,
			BigDecimal value, BigDecimal max) {
		Metric metric = NAMES.get(unit.trim());
		if (metric == null) {
			metric = java.util.Arrays.stream(Metric.values()).filter(item -> item.name().equalsIgnoreCase(unit.trim()))
					.findFirst().orElseThrow(ConditionValueUnits::invalid);
		}
		ConditionOperator comparison = operator == null ? ConditionOperator.EQ : operator;
		if (!metricsOf(type).contains(metric) || value == null || value.signum() < 0
				|| comparison == ConditionOperator.IN
				|| (comparison == ConditionOperator.BETWEEN) != (max != null)
				|| (max != null && max.compareTo(value) < 0)) {
			throw invalid();
		}
		if (metric != Metric.GRADE_YEAR) {
			int scale = metric == Metric.GPA ? 2 : 0;
			return new Stored(metric, comparison, exact(value, scale), max == null ? null : exact(max, scale));
		}
		int from = exact(value, 0);
		if (from < 1) {
			throw invalid();
		}
		return switch (comparison) {
			case GTE -> new Stored(metric, comparison, from * 2 - 1, null);
			case LTE -> new Stored(metric, comparison, from * 2, null);
			default -> new Stored(metric, ConditionOperator.BETWEEN, from * 2 - 1,
					(max == null ? from : exact(max, 0)) * 2);
		};
	}

	private static int exact(BigDecimal value, int scale) {
		try {
			return value.movePointRight(scale).intValueExact();
		} catch (ArithmeticException e) {
			throw invalid();
		}
	}

	private static CustomException invalid() {
		return new CustomException(ErrorCode.CONDITION_CRITERION_INVALID);
	}
}
