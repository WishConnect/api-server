package com.wishconnect.domain.scholarship.eligibility;

import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.AcademicPeriod;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.Comparison;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.Condition;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.Membership;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.MembershipOperator;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.Metric;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.Numeric;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.Residence;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.Target;
import com.wishconnect.domain.scholarship.eligibility.EligibilityDecision.ConditionJudgement;
import com.wishconnect.domain.scholarship.eligibility.EligibilityDecision.Result;
import com.wishconnect.domain.scholarship.eligibility.EligibilityDecision.UnknownReason;
import com.wishconnect.domain.scholarship.util.MatchProfile;
import com.wishconnect.domain.user.entity.UserProfile;
import java.math.BigDecimal;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 화면 테스트용 조건 판정. 테스트에 필요한 기준만 계약대로 대조하고 나머지는 UNKNOWN 이다.
 *
 * <p>{@link ConditionJudge} 의 실제 구현이 머지되면 이 클래스를 지우고 실제 구현으로 바꾼다.
 */
public class FakeConditionJudge implements ConditionJudge {

	private static final BigDecimal PROFILE_SCALE = new BigDecimal("4.5");

	@Override
	public ConditionJudgement judge(Condition condition, MatchProfile profile) {
		if (condition.criterion() instanceof Numeric numeric) {
			return numeric(condition, numeric, profile.profile());
		}
		if (condition.criterion() instanceof Membership membership) {
			boolean unresolved = membership.targets().stream().anyMatch(target -> target.key() == null);
			Set<String> mine = membership.targets().stream()
					.flatMap(target -> keysOf(target, profile).stream()).collect(Collectors.toSet());
			boolean hit = membership.targets().stream().anyMatch(target -> mine.contains(target.key()));
			if (!hit && (unresolved || mine.isEmpty())) {
				return unknown(condition, unresolved ? UnknownReason.SOURCE_UNVERIFIED : UnknownReason.MISSING_PROFILE);
			}
			return known(condition, hit == (membership.operator() == MembershipOperator.INCLUDED));
		}
		if (condition.criterion() instanceof Residence residence) {
			return profile.regionIds().isEmpty() ? unknown(condition, UnknownReason.MISSING_PROFILE)
					: known(condition, residence.regions().stream()
							.anyMatch(target -> profile.regionIds().contains(Long.valueOf(target.key()))));
		}
		return unknown(condition, UnknownReason.UNSUPPORTED_CONDITION);
	}

	private static ConditionJudgement numeric(Condition condition, Numeric numeric, UserProfile user) {
		if (numeric.metric() == Metric.GPA && (numeric.academicPeriod() == null
				|| numeric.gpaScale() == null || numeric.gpaScale().compareTo(PROFILE_SCALE) != 0)) {
			return unknown(condition, UnknownReason.SOURCE_UNVERIFIED);
		}
		BigDecimal mine = switch (numeric.metric()) {
			case GPA -> numeric.academicPeriod() == AcademicPeriod.CUMULATIVE
					? user.getCumulativeGpa() : user.getSemesterGpa();
			case INCOME_BRACKET -> user.getIncomeLevel() == null ? null : BigDecimal.valueOf(user.getIncomeLevel());
			case GRADE_YEAR -> user.getGrade() == null ? null
					: new BigDecimal(user.getGrade().replaceAll("학년.*", ""));
			default -> null;
		};
		return mine == null ? unknown(condition, UnknownReason.MISSING_PROFILE)
				: known(condition, compare(mine, numeric.comparison()));
	}

	private static boolean compare(BigDecimal mine, Comparison comparison) {
		int order = mine.compareTo(comparison.value());
		return switch (comparison.operator()) {
			case EQ -> order == 0;
			case GTE -> order >= 0;
			case GT -> order > 0;
			case LTE -> order <= 0;
			case LT -> order < 0;
			case BETWEEN -> order >= 0 && mine.compareTo(comparison.upperBound()) <= 0;
		};
	}

	private static Set<String> keysOf(Target target, MatchProfile profile) {
		return switch (target.type()) {
			case SCHOOL -> profile.profile().getSchool() == null
					? Set.of() : Set.of(profile.profile().getSchool().getId().toString());
			case MAJOR_CATEGORY -> profile.majorCategoryCode() == null
					? Set.of() : Set.of(profile.majorCategoryCode());
			case FINANCIAL_AID_TYPE -> profile.interestIds().stream()
					.map(String::valueOf).collect(Collectors.toSet());
			default -> Set.of();
		};
	}

	private static ConditionJudgement known(Condition condition, boolean match) {
		return new ConditionJudgement(condition.conditionId(), match ? Result.MATCH : Result.MISMATCH, null);
	}

	private static ConditionJudgement unknown(Condition condition, UnknownReason reason) {
		return new ConditionJudgement(condition.conditionId(), Result.UNKNOWN, reason);
	}
}
