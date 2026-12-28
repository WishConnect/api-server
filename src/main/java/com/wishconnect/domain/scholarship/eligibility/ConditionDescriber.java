package com.wishconnect.domain.scholarship.eligibility;

import com.wishconnect.domain.scholarship.eligibility.EligibilityAssessment.JudgedCondition;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.AcademicPeriod;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.Condition;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.Membership;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.Numeric;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.Residence;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.ResidenceBasis;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.ResidenceSubject;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.TargetType;
import com.wishconnect.domain.scholarship.eligibility.EligibilityDecision.Result;
import com.wishconnect.domain.scholarship.util.MatchProfile;
import com.wishconnect.domain.user.entity.UserProfile;

/** 판정 결과를 사용자에게 보여줄 한 줄로 바꾼다. 판정은 하지 않는다. */
public final class ConditionDescriber {

	private ConditionDescriber() {
	}

	/** 판정 불가면 null. 이유는 {@code unknownReason} 으로 따로 전달한다. */
	public static String describe(JudgedCondition judged, MatchProfile profile) {
		Result result = judged.judgement().result();
		if (result == Result.UNKNOWN || profile == null || profile.profile() == null) {
			return null;
		}
		boolean match = result == Result.MATCH;
		Condition condition = judged.condition();
		UserProfile user = profile.profile();
		if (condition.criterion() instanceof Numeric numeric) {
			return numeric(numeric, user, match);
		}
		if (condition.criterion() instanceof Residence residence) {
			boolean currentAddress = residence.subject() == ResidenceSubject.APPLICANT
					&& residence.basis() != ResidenceBasis.ORIGIN;
			return (match ? "거주지역 일치" : "거주지역 불일치")
					+ mine(currentAddress && user.getRegion() != null ? user.getRegion().getName() : null);
		}
		return switch (condition.type()) {
			case UNIVERSITY_TYPE -> (match ? "대상 학교 일치" : "다른 학교 대상")
					+ mine(user.getSchool() == null ? null : user.getSchool().getName());
			case REGION_RESIDENCY -> (match ? "거주지역 일치" : "거주지역 불일치")
					+ mine(user.getRegion() == null ? null : user.getRegion().getName());
			case MAJOR_FIELD -> (byCategory(condition) ? "전공 계열 " : "전공 ") + (match ? "일치" : "불일치");
			case FINANCIAL_AID_TYPE -> match ? "관심 지원분야와 일치" : "관심 지원분야와 다름";
			case RESTRICTION -> match ? "지원 제한 해당 없음" : "지원 제한 대상";
			case SPECIFIC_QUALIFICATION -> match ? "지원 자격 해당" : "지원 자격 미해당";
			default -> match ? "조건 충족" : "조건 불충족";
		};
	}

	private static String numeric(Numeric numeric, UserProfile user, boolean match) {
		String outcome = match ? " 충족" : " 불충족";
		return switch (numeric.metric()) {
			case INCOME_BRACKET -> "소득분위" + outcome
					+ mine(user.getIncomeLevel() == null ? null : user.getIncomeLevel() + "분위");
			case GPA -> "성적 기준" + outcome + mine(gpa(numeric.academicPeriod(), user));
			case GRADE_YEAR -> "학년 기준" + outcome + mine(user.getGrade());
			case SEMESTER -> "학기 기준" + outcome + mine(user.getGrade());
			case EARNED_CREDITS -> "이수학점 기준" + outcome;
			case PERCENTILE -> "백분위 기준" + outcome;
		};
	}

	private static String gpa(AcademicPeriod period, UserProfile user) {
		if (period == AcademicPeriod.PREVIOUS_SEMESTER && user.getSemesterGpa() != null) {
			return "직전 학기 평점 " + user.getSemesterGpa();
		}
		return period == AcademicPeriod.CUMULATIVE && user.getCumulativeGpa() != null
				? "누적 평점 " + user.getCumulativeGpa() : null;
	}

	private static boolean byCategory(Condition condition) {
		return condition.criterion() instanceof Membership membership && membership.targets().stream()
				.allMatch(target -> target.type() == TargetType.MAJOR_CATEGORY);
	}

	private static String mine(String value) {
		return value == null ? "" : "(" + value + ")";
	}
}
