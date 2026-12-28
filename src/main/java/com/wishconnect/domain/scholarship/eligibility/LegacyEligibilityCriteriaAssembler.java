package com.wishconnect.domain.scholarship.eligibility;

import com.wishconnect.domain.common.entity.MajorCategory;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.AcademicPeriod;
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
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.Target;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.TargetType;
import com.wishconnect.domain.scholarship.entity.ConditionNecessity;
import com.wishconnect.domain.scholarship.entity.ConditionOperator;
import com.wishconnect.domain.scholarship.entity.ConditionRef;
import com.wishconnect.domain.scholarship.entity.ConditionType;
import com.wishconnect.domain.scholarship.entity.Scholarship;
import com.wishconnect.domain.scholarship.entity.ScholarshipCondition;
import com.wishconnect.domain.user.entity.EnrollmentStatus;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * 원문을 검증하지 않은 기존 조건 행을 계약 v1 형식으로 옮긴다. 결과는 언제나 {@code UNVERIFIED} 다.
 *
 * <p>{@code value_int} 한 칸에 지원구간과 중위소득 비율, 평점×100 과 이수학점처럼 다른 단위가 섞여 있어
 * 저장값만으로는 단위를 알 수 없다. 그래서 <b>문장 전체가 정형 문구이고 저장값이 그 문구와 어긋나지 않을 때만</b>
 * 구체적인 기준으로 바꾼다. 일부만 읽히는 문장("3구간 이하 또는 수급자")은 {@code Manual} 로 둔다.
 *
 * <p>지역·대학·특수 자격·추천 조건은 항상 {@code Manual} 이다. 참조를 해석할 때 실패한 라벨이 버려져
 * 저장된 참조가 원문의 전체 대상인지 알 수 없고, 거주 주체·기간도 남아 있지 않다.
 *
 * <p>스프링 빈이 아니다. {@link StoredEligibilityCriteriaAssembler} 가 옛 형식의 행에만 쓴다.
 */
public class LegacyEligibilityCriteriaAssembler implements EligibilityCriteriaAssembler {

	private static final Criterion UNVERIFIED = new Manual(ManualReason.SOURCE_UNVERIFIED);

	private static final Pattern INCOME = Pattern.compile(
			"(?:소득|학자금 ?지원)? ?(\\d{1,2}) ?(?:분위|구간) ?(?:이하|이내)");

	private static final Pattern YEAR_BOUND = Pattern.compile("([1-6])학년 ?(이상|이하)");
	private static final Pattern YEAR_RANGE = Pattern.compile("([1-6])(?:학년)? ?[~-] ?([1-6])학년");
	private static final Pattern YEAR = Pattern.compile("([1-6])학년");
	private static final Pattern SEMESTER_RANGE = Pattern.compile(
			"(?:대학 ?)?(\\d{1,2})(?:학기)? ?[~-] ?(?:대학 ?)?(\\d{1,2})학기");
	private static final Pattern SEMESTER_MIN = Pattern.compile("(?:대학 ?)?(\\d{1,2})학기 ?이상");

	private static final String PERIOD = "(?:(직전 ?학기|누적) ?)?";
	private static final Pattern GPA = Pattern.compile(PERIOD
			+ "(?:평점 ?평균|평균 ?평점|평점|학점) ?(\\d\\.\\d{1,2})(?: ?/ ?(\\d\\.\\d))? ?점? ?이상(?:인 자)?"
			+ "(?: ?\\((\\d\\.\\d) ?만점\\))?");
	private static final Pattern CREDITS = Pattern.compile(PERIOD + "(\\d{1,3}) ?학점 ?이상(?: ?(?:이수|취득)(?:한 자|자)?)?");
	private static final Pattern PERCENTILE = Pattern.compile(PERIOD + "백분위 ?(\\d{1,3}) ?점? ?이상");

	private static final Pattern ON_LEAVE_EXCLUDED = Pattern.compile("휴학생(?:은)? ?(?:제외|지원 ?불가|신청 ?불가)");

	@Override
	public EligibilityCriteria assemble(Scholarship scholarship, List<ScholarshipCondition> conditions) {
		Objects.requireNonNull(scholarship, "scholarship");
		List<Condition> assembled = new ArrayList<>();
		for (int i = 0; i < conditions.size(); i++) {
			ScholarshipCondition row = conditions.get(i);
			// 통합 공고는 조건이 어느 장학금의 것인지 알 수 없어 공통 필수 조건으로 대조하면 안 된다.
			Criterion criterion = scholarship.isCombined() ? UNVERIFIED : criterionOf(row);
			assembled.add(new Condition(idOf(row, i), row.getConditionType(), necessityOf(row),
					criterion, evidenceOf(row)));
		}
		return new EligibilityCriteria(DataStatus.UNVERIFIED, null, assembled, List.of());
	}

	/** 저장 전 행은 id 가 없다. 저장된 id(숫자)와 겹치지 않는 자리 번호로 구분한다. */
	private static String idOf(ScholarshipCondition row, int index) {
		return row.getId() == null ? "unsaved-" + index : row.getId().toString();
	}

	private static ConditionNecessity necessityOf(ScholarshipCondition row) {
		return row.getConditionType() == ConditionType.FINANCIAL_AID_TYPE
				? ConditionNecessity.PREFERRED : row.getNecessity();
	}

	/** 저장된 문장은 남기되, 어느 문서에서 확인했는지는 알 수 없으므로 출처는 비운다. */
	private static Evidence evidenceOf(ScholarshipCondition row) {
		String text = row.getValueString();
		return text == null || text.isBlank() ? null : new Evidence(null, text);
	}

	private static Criterion criterionOf(ScholarshipCondition row) {
		String text = row.getValueString() == null ? "" : row.getValueString().replaceAll("\\s+", " ").trim();
		Criterion criterion = switch (row.getConditionType()) {
			case INCOME_CRITERIA -> income(row, text);
			case GRADE_LEVEL -> grade(row, text);
			case ACADEMIC_CRITERIA -> academic(row, text);
			case MAJOR_FIELD -> majorCategory(row, text);
			case RESTRICTION -> enrollmentRestriction(row, text);
			case FINANCIAL_AID_TYPE -> financialAid(row);
			default -> null;
		};
		return criterion == null ? UNVERIFIED : criterion;
	}

	private static Criterion income(ScholarshipCondition row, String text) {
		Matcher matcher = INCOME.matcher(text);
		if (!matcher.matches()) {
			return null;
		}
		int bracket = Integer.parseInt(matcher.group(1));
		return bracket >= 1 && bracket <= 10 && storedAgrees(row, ConditionOperator.LTE, bracket, null)
				? numeric(Metric.INCOME_BRACKET, Operator.LTE, bracket, null) : null;
	}

	/** 학년은 학기로 환산해 저장된다(N학년 = 2N-1 ~ 2N학기). 원문 단위는 학년 그대로 전달한다. */
	private static Criterion grade(ScholarshipCondition row, String text) {
		Matcher bound = YEAR_BOUND.matcher(text);
		if (bound.matches()) {
			int year = Integer.parseInt(bound.group(1));
			boolean min = bound.group(2).equals("이상");
			// 규칙 파서는 "2학년 이상" 을 2학년(3~4학기)으로 저장한다. 원문과 어긋나므로 바꾸지 않는다.
			return storedAgrees(row, min ? ConditionOperator.GTE : ConditionOperator.LTE,
					min ? year * 2 - 1 : year * 2, null)
					? numeric(Metric.GRADE_YEAR, min ? Operator.GTE : Operator.LTE, year, null) : null;
		}
		Matcher single = YEAR.matcher(text);
		if (single.matches()) {
			int year = Integer.parseInt(single.group(1));
			return storedAgrees(row, ConditionOperator.BETWEEN, year * 2 - 1, year * 2)
					? numeric(Metric.GRADE_YEAR, Operator.EQ, year, null) : null;
		}
		Matcher years = YEAR_RANGE.matcher(text);
		if (years.matches()) {
			int from = Integer.parseInt(years.group(1));
			int to = Integer.parseInt(years.group(2));
			return from < to && storedAgrees(row, ConditionOperator.BETWEEN, from * 2 - 1, to * 2)
					? numeric(Metric.GRADE_YEAR, Operator.BETWEEN, from, to) : null;
		}
		Matcher semesters = SEMESTER_RANGE.matcher(text);
		if (semesters.matches()) {
			int from = Integer.parseInt(semesters.group(1));
			int to = Integer.parseInt(semesters.group(2));
			return from >= 1 && from < to && to <= 12 && storedAgrees(row, ConditionOperator.BETWEEN, from, to)
					? numeric(Metric.SEMESTER, Operator.BETWEEN, from, to) : null;
		}
		Matcher semesterMin = SEMESTER_MIN.matcher(text);
		if (semesterMin.matches()) {
			int from = Integer.parseInt(semesterMin.group(1));
			return from >= 1 && from <= 12 && storedAgrees(row, ConditionOperator.GTE, from, null)
					? numeric(Metric.SEMESTER, Operator.GTE, from, null) : null;
		}
		return null;
	}

	/** 학기 기준과 만점은 문장에 있을 때만 넣는다. 저장 규약의 "4.5 만점" 은 원문 근거가 아니다. */
	private static Criterion academic(ScholarshipCondition row, String text) {
		Matcher gpa = GPA.matcher(text);
		if (gpa.matches()) {
			BigDecimal value = new BigDecimal(gpa.group(2));
			String scaleText = gpa.group(3) != null ? gpa.group(3) : gpa.group(4);
			BigDecimal scale = scaleText == null ? null : new BigDecimal(scaleText);
			boolean valid = scale == null || value.compareTo(scale) <= 0;
			return valid && storedAgrees(row, ConditionOperator.GTE, value.movePointRight(2).intValueExact(), null)
					? new Numeric(Metric.GPA, new Comparison(Operator.GTE, value, null), periodOf(gpa.group(1)), scale)
					: null;
		}
		Matcher credits = CREDITS.matcher(text);
		if (credits.matches()) {
			return academicCount(row, Metric.EARNED_CREDITS, credits);
		}
		Matcher percentile = PERCENTILE.matcher(text);
		if (percentile.matches() && Integer.parseInt(percentile.group(2)) <= 100) {
			return academicCount(row, Metric.PERCENTILE, percentile);
		}
		return null;
	}

	private static Criterion academicCount(ScholarshipCondition row, Metric metric, Matcher matcher) {
		int value = Integer.parseInt(matcher.group(2));
		return storedAgrees(row, ConditionOperator.GTE, value, null)
				? new Numeric(metric, new Comparison(Operator.GTE, BigDecimal.valueOf(value), null),
						periodOf(matcher.group(1)), null)
				: null;
	}

	private static AcademicPeriod periodOf(String text) {
		if (text == null) {
			return null;
		}
		return text.startsWith("직전") ? AcademicPeriod.PREVIOUS_SEMESTER : AcademicPeriod.CUMULATIVE;
	}

	/** 문장이 계열 이름만 나열하고 참조가 그 전부와 같을 때만 쓴다. 세부 전공을 계열로 넓히지 않는다. */
	private static Criterion majorCategory(ScholarshipCondition row, String text) {
		List<Target> targets = new ArrayList<>();
		for (String label : text.split("[\\s,/·]+")) {
			MajorCategory category = MajorCategory.from(label);
			if (category == null) {
				return null;
			}
			targets.add(new Target(TargetType.MAJOR_CATEGORY, category.name(), label));
		}
		Set<ConditionRef> named = targets.stream()
				.map(target -> ConditionRef.ofCode(target.key())).collect(Collectors.toSet());
		return named.equals(row.getRefs()) ? new Membership(MembershipOperator.INCLUDED, targets) : null;
	}

	private static Criterion enrollmentRestriction(ScholarshipCondition row, String text) {
		String onLeave = EnrollmentStatus.ON_LEAVE.name();
		if (!ON_LEAVE_EXCLUDED.matcher(text).matches()
				|| !Set.of(ConditionRef.ofCode(onLeave)).equals(row.getRefs())) {
			return null;
		}
		return new Membership(MembershipOperator.EXCLUDED,
				List.of(new Target(TargetType.ENROLLMENT_STATUS, onLeave, "휴학생")));
	}

	/** 우대로만 쓰므로 참조가 원문의 일부여도 자격을 바꾸지 않는다. */
	private static Criterion financialAid(ScholarshipCondition row) {
		List<Target> targets = row.getRefs().stream()
				.map(ConditionRef::getRefId)
				.filter(Objects::nonNull)
				.map(id -> new Target(TargetType.FINANCIAL_AID_TYPE, id.toString(), null))
				.toList();
		return targets.isEmpty() ? null : new Membership(MembershipOperator.INCLUDED, targets);
	}

	/** 저장된 수치가 없거나 문장에서 읽은 값과 같은지. */
	private static boolean storedAgrees(ScholarshipCondition row, ConditionOperator operator,
			Integer value, Integer max) {
		if (row.getValueInt() == null && row.getValueIntMax() == null) {
			return true;
		}
		return row.getOperator() == operator
				&& Objects.equals(row.getValueInt(), value) && Objects.equals(row.getValueIntMax(), max);
	}

	private static Numeric numeric(Metric metric, Operator operator, int value, Integer upperBound) {
		return new Numeric(metric, new Comparison(operator, BigDecimal.valueOf(value),
				upperBound == null ? null : BigDecimal.valueOf(upperBound)), null, null);
	}
}
