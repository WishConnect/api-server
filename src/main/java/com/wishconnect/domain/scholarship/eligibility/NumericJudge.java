package com.wishconnect.domain.scholarship.eligibility;

import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.AcademicPeriod;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.Comparison;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.Numeric;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.Operator;
import com.wishconnect.domain.scholarship.eligibility.EligibilityDecision.UnknownReason;
import com.wishconnect.domain.user.entity.UserProfile;
import java.math.BigDecimal;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 수치 조건을 같은 단위의 프로필 값과 비교한다.
 *
 * <p>공고 쪽 결함을 먼저 확인한다. 기준이 잘못된 조건은 프로필을 채워도 판정할 수 없기 때문이다.
 */
final class NumericJudge {

	/** 프로필 평점은 만점을 저장하지 않고 0~4.5만 입력받는다. */
	private static final BigDecimal PROFILE_GPA_SCALE = new BigDecimal("4.5");
	private static final BigDecimal MAX_PERCENTILE = BigDecimal.valueOf(100);
	private static final int MAX_INCOME_BRACKET = 10;

	/** "3학년", "3학년 1학기". 뒤의 학기는 그 학년 안의 학기다. */
	private static final Pattern PROFILE_GRADE = Pattern.compile("([1-6])\\s*학년(?:\\s*([12])\\s*학기)?");

	private NumericJudge() {
	}

	/** @param profile 프로필이 없으면 null */
	static Outcome judge(Numeric numeric, UserProfile profile) {
		if (numeric.metric() == null || !isComplete(numeric.comparison())) {
			return Outcome.unknown(UnknownReason.SOURCE_UNVERIFIED);
		}
		Comparison comparison = numeric.comparison();
		return switch (numeric.metric()) {
			case GPA -> gpa(numeric, profile);
			case PERCENTILE -> within(comparison, BigDecimal.ZERO, MAX_PERCENTILE)
					? Outcome.unknown(UnknownReason.MISSING_PROFILE)
					: Outcome.unknown(UnknownReason.SOURCE_UNVERIFIED);
			case EARNED_CREDITS -> Outcome.unknown(UnknownReason.MISSING_PROFILE);
			case GRADE_YEAR -> isInteger(comparison)
					? compareAll(comparison, gradeYears(profile))
					: Outcome.unknown(UnknownReason.SOURCE_UNVERIFIED);
			case SEMESTER -> isInteger(comparison)
					? compareAll(comparison, semesters(profile))
					: Outcome.unknown(UnknownReason.SOURCE_UNVERIFIED);
			case INCOME_BRACKET -> isInteger(comparison)
					&& within(comparison, BigDecimal.ZERO, BigDecimal.valueOf(MAX_INCOME_BRACKET))
					? compareAll(comparison, incomeBrackets(profile))
					: Outcome.unknown(UnknownReason.SOURCE_UNVERIFIED);
		};
	}

	/** 만점이나 기준 학기를 추정하지 않고, 기준 학기의 평점이 없을 때 다른 학기 평점으로 대신하지 않는다. */
	private static Outcome gpa(Numeric numeric, UserProfile profile) {
		BigDecimal scale = numeric.gpaScale();
		if (scale == null || numeric.academicPeriod() == null
				|| !within(numeric.comparison(), BigDecimal.ZERO, scale)) {
			return Outcome.unknown(UnknownReason.SOURCE_UNVERIFIED);
		}
		if (scale.compareTo(PROFILE_GPA_SCALE) != 0) {
			return Outcome.unknown(UnknownReason.UNSUPPORTED_CONDITION);
		}
		if (profile == null) {
			return Outcome.unknown(UnknownReason.MISSING_PROFILE);
		}
		BigDecimal gpa = numeric.academicPeriod() == AcademicPeriod.PREVIOUS_SEMESTER
				? profile.getSemesterGpa() : profile.getCumulativeGpa();
		if (gpa == null || gpa.signum() < 0 || gpa.compareTo(PROFILE_GPA_SCALE) > 0) {
			return Outcome.unknown(UnknownReason.MISSING_PROFILE);
		}
		return Outcome.of(satisfies(numeric.comparison(), gpa));
	}

	/** 사용자가 해당할 수 있는 값이 모두 조건 안이면 충족, 모두 밖이면 불충족, 걸치면 판단할 수 없다. */
	private static Outcome compareAll(Comparison comparison, List<Integer> candidates) {
		long satisfied = candidates.stream()
				.filter(candidate -> satisfies(comparison, BigDecimal.valueOf(candidate)))
				.count();
		if (candidates.isEmpty() || (satisfied > 0 && satisfied < candidates.size())) {
			return Outcome.unknown(UnknownReason.MISSING_PROFILE);
		}
		return Outcome.of(satisfied > 0);
	}

	private static List<Integer> gradeYears(UserProfile profile) {
		Matcher grade = gradeOf(profile);
		return grade == null ? List.of() : List.of(Integer.parseInt(grade.group(1)));
	}

	private static List<Integer> semesters(UserProfile profile) {
		Matcher grade = gradeOf(profile);
		if (grade == null) {
			return List.of();
		}
		int first = Integer.parseInt(grade.group(1)) * 2 - 1;
		return grade.group(2) == null
				? List.of(first, first + 1)
				: List.of(first + Integer.parseInt(grade.group(2)) - 1);
	}

	/** 학년 표기는 자유 입력이라 전체가 정형 문구일 때만 읽는다. */
	private static Matcher gradeOf(UserProfile profile) {
		if (profile == null || profile.getGrade() == null) {
			return null;
		}
		Matcher matcher = PROFILE_GRADE.matcher(profile.getGrade().trim());
		return matcher.matches() ? matcher : null;
	}

	private static List<Integer> incomeBrackets(UserProfile profile) {
		Integer level = profile == null ? null : profile.getIncomeLevel();
		return level == null || level < 0 || level > MAX_INCOME_BRACKET ? List.of() : List.of(level);
	}

	private static boolean satisfies(Comparison comparison, BigDecimal actual) {
		int order = actual.compareTo(comparison.value());
		return switch (comparison.operator()) {
			case EQ -> order == 0;
			case GTE -> order >= 0;
			case GT -> order > 0;
			case LTE -> order <= 0;
			case LT -> order < 0;
			case BETWEEN -> order >= 0 && actual.compareTo(comparison.upperBound()) <= 0;
		};
	}

	private static boolean isComplete(Comparison comparison) {
		if (comparison == null || comparison.operator() == null || comparison.value() == null) {
			return false;
		}
		return comparison.operator() == Operator.BETWEEN
				? comparison.upperBound() != null && comparison.value().compareTo(comparison.upperBound()) <= 0
				: comparison.upperBound() == null;
	}

	private static boolean within(Comparison comparison, BigDecimal min, BigDecimal max) {
		BigDecimal top = comparison.upperBound() == null ? comparison.value() : comparison.upperBound();
		return comparison.value().compareTo(min) >= 0 && top.compareTo(max) <= 0;
	}

	private static boolean isInteger(Comparison comparison) {
		return isInteger(comparison.value())
				&& (comparison.upperBound() == null || isInteger(comparison.upperBound()));
	}

	private static boolean isInteger(BigDecimal value) {
		return value.stripTrailingZeros().scale() <= 0;
	}
}
