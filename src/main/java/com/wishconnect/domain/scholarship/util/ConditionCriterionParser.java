package com.wishconnect.domain.scholarship.util;

import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.AcademicPeriod;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.Metric;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.ResidenceBasis;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.ResidenceSubject;
import com.wishconnect.domain.scholarship.entity.ConditionOperator;
import com.wishconnect.domain.scholarship.entity.ConditionType;
import com.wishconnect.domain.scholarship.entity.CriterionStatus;
import java.math.BigDecimal;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 조건 원문에서 수치의 <b>단위와 비교 방식</b>을 읽는다. 규칙 파서와 LLM 파서가 함께 써서 같은 문장을 같은 뜻으로 저장한다.
 *
 * <p>원문 전체의 뜻을 옮길 수 있을 때만 {@code STRUCTURED} 를 준다. "또는"·"예외"처럼 수치만으로는 뜻이 달라지는
 * 문장은 {@code UNSUPPORTED} 로 둔다. 이때도 읽은 수치는 남기지만 자동 판정에 쓰면 안 된다.
 *
 * <p>저장 규약: 평점은 100배 정수, 학년은 학기로 환산(N학년 = 2N-1 ~ 2N학기). {@code metric} 이 원래 단위를 말해 준다.
 */
public final class ConditionCriterionParser {

	/** 조건 한 줄에 저장할 값. {@code metric} 이 없으면 수치도 없다. */
	public record Numeric(CriterionStatus status, Metric metric, ConditionOperator operator,
			Integer value, Integer max, AcademicPeriod period, BigDecimal gpaScale) {

		static final Numeric NONE = new Numeric(CriterionStatus.UNSUPPORTED, null, null, null, null, null, null);

		Numeric unsupported() {
			return new Numeric(CriterionStatus.UNSUPPORTED, metric, operator, value, max, period, gpaScale);
		}
	}

	/** 거주 조건의 주체·기준·기간. 읽지 못한 칸은 null 이다. */
	public record Residence(CriterionStatus status, ResidenceSubject subject, ResidenceBasis basis,
			Integer minMonths, LocalDate since) { }

	private static final String TILDE = "[~∼〜-]";

	/** "2026학년도 2학기", "2026-2학기" 처럼 때를 가리키는 말. 학년·학기 요건이 아니다. */
	private static final Pattern CALENDAR = Pattern.compile(
			"(?:19|20)?\\d{2} ?(?:학년도|년도|년|-) ?(?:제 ?)?\\d ?학기|(?:19|20)\\d{2} ?(?:학년도|년도|년)|\\d{2} ?학년도");
	private static final Pattern ON_LEAVE_EXCLUDED = Pattern.compile(
			"휴학(?:생|자|중인 자)?[은는]? ?(?:제외|(?:지원|신청)? ?불가(?:능)?)");
	/** 수치 하나만으로는 뜻이 달라지는 문장. */
	private static final Pattern AMBIGUOUS = Pattern.compile(
			"또는|혹은|거나|다만|(?<![가-힣])단[, ]|예외|제외|면제|미적용|적용하지|무관|중 ?하나|택 ?1|완화");

	private static final Pattern INCOME_RANGE = Pattern.compile(
			"(기초[가-힣]*|(?<!\\d)\\d{1,2}) ?(?:분위|구간)? ?" + TILDE + " ?(\\d{1,2}) ?(?:분위|구간)(?: ?(?:이하|이내|까지))?");
	private static final Pattern INCOME_BOUND = Pattern.compile(
			"(?<!\\d)(\\d{1,2}) ?(?:분위|구간) ?(이하|이내|까지|미만|이상|초과)");
	private static final Pattern INCOME_BARE = Pattern.compile("(?<!\\d)(\\d{1,2}) ?(?:분위|구간)");
	/** 지원구간과 다른 소득 기준. 함께 있으면 구간만으로 판정하지 않는다. */
	private static final Pattern OTHER_INCOME = Pattern.compile("중위 ?소득|%|퍼센트|수급|차상위|한부모");

	private static final String SCALE_NOTE = "(?: ?/ ?\\d(?:\\.\\d{1,2})?| ?\\([^)]{0,15}만점[^)]{0,6}\\)| ?\\((?![^)]*(?:권장|우대|희망|가산))[^)\\d]{1,20}\\))?";
	private static final Pattern GPA = Pattern.compile(
			"(?<![\\d.])(\\d)[.,](\\d{1,2})(?!\\d) ?점?" + SCALE_NOTE + " ?점? ?(이상|이하|미만|초과)");
	private static final Pattern SCALE = Pattern.compile(
			"(?<![\\d.])(\\d\\.\\d{1,2}) ?점? ?만점|\\d ?점? ?/ ?(\\d\\.\\d{1,2})(?!\\d)");
	private static final Pattern CREDITS = Pattern.compile("(?<![\\d.])(\\d{1,3}) ?학점 ?(?:을 ?)?(이상|이하|미만|초과)");
	private static final Pattern PERCENTILE = Pattern.compile(
			"백분위[^\\d]{0,10}(\\d{1,3})(?![\\d.]) ?(?:점|%)? ?(이상|이하|미만|초과)");
	/** 읽지 못하고 남은 성적 수치. 있으면 읽은 수치만으로 판정하면 안 된다. */
	private static final Pattern UNREAD_SCORE = Pattern.compile(
			"(?<![\\d.])\\d\\.\\d{1,2}(?![\\d.])|(?:평점|평균|성적|백분위)[^\\d]{0,10}\\d");
	private static final Pattern PERIOD = Pattern.compile("(직전 ?(?:정규 ?)?학기|직전학년도? ?\\d학기)|누적|전체 ?(?:학기|평점|성적)|총 ?평점");

	private static final Pattern YEAR_RANGE = Pattern.compile(
			"(?<![\\d.])([1-6]) ?(?:학년)? ?" + TILDE + " ?([1-6]) ?학년(?!도)");
	private static final Pattern YEAR_LIST = Pattern.compile(
			"(?<![\\d.])[1-6](?: ?학년)?(?: ?[,·/] ?[1-6](?: ?학년)?)* ?[,·/] ?[1-6] ?학년(?!도)");
	private static final Pattern YEAR_BOUND = Pattern.compile(
			"(?<![\\d.])([1-6]) ?학년(?!도) ?(?:재학생 ?)?(이상|부터|이하|까지|미만|초과)");
	private static final Pattern YEAR = Pattern.compile("(?<![\\d.])([1-6]) ?학년(?!도)");
	private static final Pattern SEMESTER_RANGE = Pattern.compile(
			"(?<![\\d.])(\\d{1,2}) ?(?:학기)? ?(?:부터|" + TILDE + ") ?(?:대학 ?)?(\\d{1,2}) ?학기(?: ?까지)?");
	private static final Pattern SEMESTER_BOUND = Pattern.compile(
			"(?<![\\d.])(\\d{1,2}) ?학기 ?(?:재학생 ?)?(이상|부터|이하|이내|까지|미만|초과)");
	private static final Pattern SEMESTER_BARE = Pattern.compile("(?<![\\d.])\\d{1,2} ?학기");
	/** 재학 중인 학기가 아니라 이수한 학기 수를 말하거나, 학부 학년만으로 나눌 수 없는 대상. */
	private static final Pattern OTHER_GRADE = Pattern.compile("이수|수료|등록|잔여|남은|신입생|대학원|석사|박사");
	/** 공공데이터 "학년구분" 의 정해진 표기: 대학신입생/대학2학기/…/대학8학기이상 */
	private static final Pattern GRADE_TOKEN = Pattern.compile("대학 ?(?:(신입생)|(\\d{1,2}) ?학기) ?(이상)?");

	/** 요건의 뜻을 바꾸지 않는 말. 이걸 빼고도 남는 글자가 있으면 원문 전체를 옮긴 것이 아니다. */
	private static final Pattern FILLER = Pattern.compile(
			"학자금|지원 ?구간|지원|소득 ?분위|소득|한국장학재단|산정|기준|구간|분위|성적|평점|평균|학점|취득|이수|백분위|직전|정규|학기"
					+ "|누적|전체|대학교|대학생|대학|학부|재학생|재학|재적|학생|신청|자격|해당|가능|만점|현재|본인"
					+ "|이며|이고|이어야|하는|으로|인|자|중|의|에|은|는|이|가|을|를|로|한|및|점|[^가-힣A-Za-z0-9]");

	private ConditionCriterionParser() {
	}

	private record Clause(Metric metric, ConditionOperator operator, Integer value, Integer max, int start) {
		boolean sameValue(Clause other) {
			return metric == other.metric && operator == other.operator
					&& Objects.equals(value, other.value) && Objects.equals(max, other.max);
		}
	}

	/**
	 * 문장에서 이 유형의 수치 기준을 모두 읽는다. 읽을 수 없으면 수치 없는 {@code UNSUPPORTED} 하나를 낸다.
	 *
	 * @param wholeRequirement 문장 전체가 이 조건 하나를 설명하는지. 공공데이터 칸처럼 다른 요건이 섞였는지
	 *                         확인할 사람이 없으면 true 로 두고, 남는 말이 있으면 자동 판정에서 뺀다
	 */
	public static List<Numeric> parseNumeric(ConditionType type, String rawText, boolean wholeRequirement) {
		if (rawText == null || rawText.isBlank()) {
			return List.of(Numeric.NONE);
		}
		String text = rawText.replaceAll("\\s+", " ").trim();
		if (type == ConditionType.GRADE_LEVEL) {
			Numeric enumerated = enumeratedSemesters(text);
			if (enumerated != null) {
				return List.of(enumerated);
			}
		}
		StringBuilder buffer = new StringBuilder(text);
		blank(buffer, CALENDAR);
		blank(buffer, ON_LEAVE_EXCLUDED);
		boolean ambiguous = AMBIGUOUS.matcher(buffer).find();
		String masked = buffer.toString();

		List<Clause> clauses = new ArrayList<>();
		switch (type) {
			case INCOME_CRITERIA -> ambiguous |= income(buffer, clauses);
			case ACADEMIC_CRITERIA -> ambiguous |= academic(buffer, clauses);
			case GRADE_LEVEL -> ambiguous |= grade(buffer, clauses);
			default -> { }
		}
		clauses = distinct(clauses);
		if (clauses.isEmpty()) {
			return List.of(Numeric.NONE);
		}
		Set<BigDecimal> scales = scalesIn(masked);
		BigDecimal scale = scales.size() == 1 ? scales.iterator().next() : null;
		List<Numeric> numerics = clauses.stream().map(clause -> toNumeric(clause, masked, scale)).toList();

		long metrics = clauses.stream().map(Clause::metric).distinct().count();
		ambiguous |= metrics < clauses.size() || scales.size() > 1
				|| (type == ConditionType.GRADE_LEVEL && clauses.size() > 1)
				|| (wholeRequirement && (clauses.size() > 1 || hasOtherRequirement(buffer.toString())));
		if (ambiguous) {
			// 예전 판정 코드가 읽는 첫 수치는 남긴다. 자동 판정 불가 표시가 함께 간다.
			return List.of(numerics.get(0).unsupported());
		}
		return numerics;
	}

	/** 저장할 수 없는 수치(예: "평점 3.0 초과")는 단위만 알고 판정은 하지 않는다. */
	private static Numeric toNumeric(Clause clause, String text, BigDecimal scale) {
		if (clause.value() == null) {
			return Numeric.NONE;
		}
		boolean gpa = clause.metric() == Metric.GPA;
		boolean academic = gpa || clause.metric() == Metric.EARNED_CREDITS || clause.metric() == Metric.PERCENTILE;
		boolean aboveScale = gpa && scale != null
				&& BigDecimal.valueOf(clause.value(), 2).compareTo(scale) > 0;
		return new Numeric(aboveScale ? CriterionStatus.UNSUPPORTED : CriterionStatus.STRUCTURED,
				clause.metric(), clause.operator(), clause.value(), clause.max(),
				academic ? periodBefore(text, clause.start()) : null, gpa ? scale : null);
	}

	/** @return 구간만으로 판정할 수 없는 문장이면 true */
	private static boolean income(StringBuilder buffer, List<Clause> clauses) {
		boolean ambiguous = false;
		Matcher range = INCOME_RANGE.matcher(buffer.toString());
		while (range.find()) {
			int upper = Integer.parseInt(range.group(2));
			boolean fromBottom = range.group(1).startsWith("기초") || Integer.parseInt(range.group(1)) <= 1;
			ambiguous |= !fromBottom;
			addBracket(clauses, ConditionOperator.LTE, upper, range.start());
		}
		blank(buffer, INCOME_RANGE);
		Matcher bound = INCOME_BOUND.matcher(buffer.toString());
		while (bound.find()) {
			int level = Integer.parseInt(bound.group(1));
			switch (bound.group(2)) {
				case "미만" -> addBracket(clauses, ConditionOperator.LTE, level - 1, bound.start());
				case "이상" -> addBracket(clauses, ConditionOperator.GTE, level, bound.start());
				case "초과" -> addBracket(clauses, ConditionOperator.GTE, level + 1, bound.start());
				default -> addBracket(clauses, ConditionOperator.LTE, level, bound.start());
			}
		}
		blank(buffer, INCOME_BOUND);
		Matcher bare = INCOME_BARE.matcher(buffer.toString());
		if (bare.find()) {
			// 비교 방식이 없는 "8구간". 예전 규약대로 상한으로 남기되 자동 판정에서는 뺀다.
			ambiguous = true;
			addBracket(clauses, ConditionOperator.LTE, Integer.parseInt(bare.group(1)), bare.start());
		}
		return ambiguous || OTHER_INCOME.matcher(buffer).find();
	}

	private static void addBracket(List<Clause> clauses, ConditionOperator operator, int level, int start) {
		if (level >= 1 && level <= 10) {
			clauses.add(new Clause(Metric.INCOME_BRACKET, operator, level, null, start));
		}
	}

	/** @return 읽지 못한 성적 수치가 남아 있으면 true */
	private static boolean academic(StringBuilder buffer, List<Clause> clauses) {
		Matcher gpa = GPA.matcher(buffer.toString());
		while (gpa.find()) {
			String fraction = gpa.group(2);
			int value = Integer.parseInt(gpa.group(1)) * 100
					+ Integer.parseInt(fraction) * (fraction.length() == 1 ? 10 : 1);
			ConditionOperator operator = inclusive(gpa.group(3));
			boolean storable = operator != null && value >= 100 && value <= 450;
			clauses.add(new Clause(Metric.GPA, operator, storable ? value : null, null, gpa.start()));
		}
		blank(buffer, GPA);
		count(buffer, clauses, PERCENTILE, Metric.PERCENTILE, 100);
		count(buffer, clauses, CREDITS, Metric.EARNED_CREDITS, 250);
		blank(buffer, SCALE);
		return UNREAD_SCORE.matcher(buffer).find();
	}

	private static void count(StringBuilder buffer, List<Clause> clauses, Pattern pattern, Metric metric, int limit) {
		Matcher matcher = pattern.matcher(buffer.toString());
		while (matcher.find()) {
			int value = Integer.parseInt(matcher.group(1));
			ConditionOperator operator = inclusive(matcher.group(2));
			clauses.add(new Clause(metric, operator, operator != null && value <= limit ? value : null,
					null, matcher.start()));
		}
		blank(buffer, pattern);
	}

	/** 저장 연산자에는 초과·미만이 없다. 소수나 점수는 이웃 정수로 바꿀 수 없어 null 로 둔다. */
	private static ConditionOperator inclusive(String word) {
		return switch (word) {
			case "이상" -> ConditionOperator.GTE;
			case "이하" -> ConditionOperator.LTE;
			default -> null;
		};
	}

	/** @return 학년·학기 하나로 판정할 수 없는 문장이면 true */
	private static boolean grade(StringBuilder buffer, List<Clause> clauses) {
		boolean ambiguous = OTHER_GRADE.matcher(buffer).find();
		Matcher range = YEAR_RANGE.matcher(buffer.toString());
		while (range.find()) {
			addYears(clauses, Integer.parseInt(range.group(1)), Integer.parseInt(range.group(2)), range.start());
		}
		blank(buffer, YEAR_RANGE);
		Matcher list = YEAR_LIST.matcher(buffer.toString());
		while (list.find()) {
			TreeSet<Integer> years = new TreeSet<>();
			Arrays.stream(list.group().split("\\D+")).filter(part -> !part.isEmpty())
					.forEach(part -> years.add(Integer.parseInt(part)));
			ambiguous |= years.last() - years.first() + 1 != years.size();
			addYears(clauses, years.first(), years.last(), list.start());
		}
		blank(buffer, YEAR_LIST);
		List<Clause> bounds = new ArrayList<>();
		Matcher bound = YEAR_BOUND.matcher(buffer.toString());
		while (bound.find()) {
			int year = Integer.parseInt(bound.group(1));
			bounds.add(switch (bound.group(2)) {
				case "이상", "부터" -> semester(Metric.GRADE_YEAR, ConditionOperator.GTE, year * 2 - 1, bound.start());
				case "초과" -> semester(Metric.GRADE_YEAR, ConditionOperator.GTE, year * 2 + 1, bound.start());
				case "미만" -> semester(Metric.GRADE_YEAR, ConditionOperator.LTE, year * 2 - 2, bound.start());
				default -> semester(Metric.GRADE_YEAR, ConditionOperator.LTE, year * 2, bound.start());
			});
		}
		blank(buffer, YEAR_BOUND);
		clauses.addAll(joinBounds(bounds));
		Matcher year = YEAR.matcher(buffer.toString());
		while (year.find()) {
			addYears(clauses, Integer.parseInt(year.group(1)), Integer.parseInt(year.group(1)), year.start());
		}
		blank(buffer, YEAR);

		Matcher semesters = SEMESTER_RANGE.matcher(buffer.toString());
		while (semesters.find()) {
			int from = Integer.parseInt(semesters.group(1));
			int to = Integer.parseInt(semesters.group(2));
			boolean valid = from >= 1 && from <= to && to <= 12;
			clauses.add(new Clause(Metric.SEMESTER, ConditionOperator.BETWEEN,
					valid ? from : null, valid ? to : null, semesters.start()));
		}
		blank(buffer, SEMESTER_RANGE);
		bounds = new ArrayList<>();
		Matcher semesterBound = SEMESTER_BOUND.matcher(buffer.toString());
		while (semesterBound.find()) {
			int value = Integer.parseInt(semesterBound.group(1));
			bounds.add(switch (semesterBound.group(2)) {
				case "이상", "부터" -> semester(Metric.SEMESTER, ConditionOperator.GTE, value, semesterBound.start());
				case "초과" -> semester(Metric.SEMESTER, ConditionOperator.GTE, value + 1, semesterBound.start());
				case "미만" -> semester(Metric.SEMESTER, ConditionOperator.LTE, value - 1, semesterBound.start());
				default -> semester(Metric.SEMESTER, ConditionOperator.LTE, value, semesterBound.start());
			});
		}
		blank(buffer, SEMESTER_BOUND);
		clauses.addAll(joinBounds(bounds));
		// "3학년 1학기" 의 학기처럼 비교 방식을 읽지 못한 말이 남으면 학년만으로 판정하지 않는다.
		return ambiguous || SEMESTER_BARE.matcher(buffer).find();
	}

	private static void addYears(List<Clause> clauses, int from, int to, int start) {
		boolean valid = from <= to;
		clauses.add(new Clause(Metric.GRADE_YEAR, ConditionOperator.BETWEEN,
				valid ? from * 2 - 1 : null, valid ? to * 2 : null, start));
	}

	private static Clause semester(Metric metric, ConditionOperator operator, int value, int start) {
		return new Clause(metric, operator, value >= 1 && value <= 12 ? value : null, null, start);
	}

	/** "2학년부터 4학년까지" 처럼 하한과 상한이 하나씩이면 범위 하나로 합친다. */
	private static List<Clause> joinBounds(List<Clause> bounds) {
		if (bounds.size() != 2 || bounds.stream().anyMatch(bound -> bound.value() == null)) {
			return bounds;
		}
		Clause low = bounds.get(0);
		Clause high = bounds.get(1);
		return low.operator() == ConditionOperator.GTE && high.operator() == ConditionOperator.LTE
				&& low.value() <= high.value()
				? List.of(new Clause(low.metric(), ConditionOperator.BETWEEN, low.value(), high.value(), low.start()))
				: bounds;
	}

	/** 정해진 표기가 아니면 null. 이어지지 않는 학기 목록은 범위로 저장하면 뜻이 넓어져 자동 판정에서 뺀다. */
	private static Numeric enumeratedSemesters(String text) {
		TreeSet<Integer> semesters = new TreeSet<>();
		int openEnded = 0;
		for (String token : text.split(" ?[/,·] ?")) {
			Matcher matcher = GRADE_TOKEN.matcher(token.trim());
			if (!matcher.matches()) {
				return null;
			}
			int semester = matcher.group(1) != null ? 1 : Integer.parseInt(matcher.group(2));
			if (semester < 1 || semester > 12) {
				return null;
			}
			semesters.add(semester);
			if (matcher.group(3) != null) {
				openEnded = Math.max(openEnded, semester);
			}
		}
		int from = semesters.first();
		int to = semesters.last();
		boolean contiguous = to - from + 1 == semesters.size() && (openEnded == 0 || openEnded == to);
		ConditionOperator operator = openEnded == to ? ConditionOperator.GTE
				: from == to ? ConditionOperator.EQ : ConditionOperator.BETWEEN;
		return new Numeric(contiguous ? CriterionStatus.STRUCTURED : CriterionStatus.UNSUPPORTED, Metric.SEMESTER,
				operator, from, operator == ConditionOperator.BETWEEN ? to : null, null, null);
	}

	/** 수치 바로 앞의 기준 학기. 앞에 없으면 문장에 한 종류만 있을 때 그것을 쓴다. */
	private static AcademicPeriod periodBefore(String text, int position) {
		AcademicPeriod before = null;
		Set<AcademicPeriod> all = new LinkedHashSet<>();
		Matcher matcher = PERIOD.matcher(text);
		while (matcher.find()) {
			AcademicPeriod period = matcher.group(1) != null
					? AcademicPeriod.PREVIOUS_SEMESTER : AcademicPeriod.CUMULATIVE;
			all.add(period);
			if (matcher.start() < position) {
				before = period;
			}
		}
		return before != null ? before : all.size() == 1 ? all.iterator().next() : null;
	}

	private static Set<BigDecimal> scalesIn(String text) {
		Set<BigDecimal> scales = new LinkedHashSet<>();
		Matcher matcher = SCALE.matcher(text);
		while (matcher.find()) {
			String value = matcher.group(1) != null ? matcher.group(1) : matcher.group(2);
			scales.add(new BigDecimal(value).stripTrailingZeros());
		}
		return scales;
	}

	private static List<Clause> distinct(List<Clause> clauses) {
		List<Clause> result = new ArrayList<>();
		for (Clause clause : clauses) {
			if (result.stream().noneMatch(clause::sameValue)) {
				result.add(clause);
			}
		}
		return result;
	}

	private static void blank(StringBuilder buffer, Pattern pattern) {
		Matcher matcher = pattern.matcher(buffer.toString());
		while (matcher.find()) {
			for (int i = matcher.start(); i < matcher.end(); i++) {
				buffer.setCharAt(i, ' ');
			}
		}
	}

	private static boolean hasOtherRequirement(String text) {
		return !FILLER.matcher(text).replaceAll("").isEmpty();
	}

	private static final Pattern ALTERNATIVE_AFTER = Pattern.compile(
			"^[\\s,.)]*(?:또는|혹은|이?거나|다만|단[, ]|(?:은|는|을|를)? ?제외|예외)");
	private static final Pattern ALTERNATIVE_BEFORE = Pattern.compile("(?:또는|혹은|거나|제외하고|단,|다만,?)\\s*$");

	/** 인용문 바로 앞뒤에 "또는"·"단,"처럼 뜻을 바꾸는 말이 있는데 인용에서 빠졌는지. */
	public static boolean isCutFromAlternative(String evidence, String body) {
		if (evidence == null || body == null) {
			return false;
		}
		// 따옴표 모양이 달라 인용 위치를 못 찾으면 잘린 인용을 놓친다.
		String text = UnivNoticeLlmParser.straightenQuotes(body.replaceAll("\\s+", " "));
		String quote = UnivNoticeLlmParser.straightenQuotes(evidence.replaceAll("\\s+", " ").trim());
		int start = quote.isEmpty() ? -1 : text.indexOf(quote);
		return start >= 0 && (ALTERNATIVE_AFTER.matcher(text.substring(start + quote.length())).find()
				|| ALTERNATIVE_BEFORE.matcher(text.substring(0, start)).find());
	}

	// ---------- 목록에서 고르는 조건 ----------

	private static final Pattern MEMBERSHIP_FILLER = Pattern.compile(
			"[가-힣]+대학교(?:\\([^)]*\\))?|재학생|재학|재적|소속|전공자|전공|대학생|학생|가정의?|자녀|해당하는|해당|본인|또는|혹은|이거나"
					+ "|및|인|자|중|의|에|은|는|이|가|을|를|로|[^가-힣A-Za-z0-9]");

	/**
	 * 참조 목록이 원문의 대상 전체와 같은지. 일부만 읽혔거나 "휴학생 제외" 외의 제한이면 자동 판정하지 않는다.
	 *
	 * @param labels      원문에서 뽑은 대상 이름
	 * @param allResolved 이름이 모두 마스터로 해석됐는지
	 */
	public static CriterionStatus membershipStatus(ConditionType type, String rawText, List<String> labels,
			boolean allResolved) {
		if (rawText == null || labels.isEmpty() || !allResolved) {
			return CriterionStatus.UNSUPPORTED;
		}
		String text = compact(rawText);
		String rest = switch (type) {
			// 지원 성격이라 자격에 쓰지 않는다. 일부만 읽혀도 자격이 달라지지 않는다.
			case FINANCIAL_AID_TYPE -> "";
			case RESTRICTION -> ON_LEAVE_EXCLUDED.matcher(rawText.replaceAll("\\s+", " ")).replaceAll("");
			case MAJOR_FIELD, SPECIFIC_QUALIFICATION -> withoutLabels(text, labels);
			default -> null;
		};
		return rest != null && MEMBERSHIP_FILLER.matcher(rest).replaceAll("").isEmpty()
				? CriterionStatus.STRUCTURED : CriterionStatus.UNSUPPORTED;
	}

	/** 원문에 없는 이름이 섞이면 null. */
	private static String withoutLabels(String text, List<String> labels) {
		String rest = text;
		List<String> longestFirst = labels.stream().map(ConditionCriterionParser::compact)
				.sorted((a, b) -> b.length() - a.length()).toList();
		for (String label : longestFirst) {
			if (label.isEmpty() || !text.contains(label)) {
				return null;
			}
			rest = rest.replace(label, " ");
		}
		return rest;
	}

	// ---------- 거주 ----------

	private static final Pattern GUARDIAN = Pattern.compile("부모|보호자|학부모|부 ?또는 ?모|직계 ?존속|세대주");
	private static final Pattern APPLICANT = Pattern.compile("본인|학생|신청자|지원자");
	private static final Pattern MIN_PERIOD = Pattern.compile("(?<!\\d)(\\d{1,2}) ?(년|개월) ?(?:이상|넘게|초과)");
	private static final Pattern DATE = Pattern.compile(
			"((?:19|20)\\d{2}) ?[.\\-년/] ?(\\d{1,2}) ?[.\\-월/] ?(\\d{1,2})(?!\\d) ?[일.]?(?: ?\\([^)]*\\))? ?(이전 ?부터|이전|전부터|부터)?");
	private static final Pattern REGION_TOKEN = Pattern.compile(
			"[가-힣]{2,}?(?:특별자치도|특별자치시|특별시|광역시|도|시|군|구)(?=[ ,·/()]|에|의|내|민|$)"
					+ "|서울|부산|대구|인천|광주|대전|울산|세종|경기|강원|충북|충남|전북|전남|경북|경남|제주");
	private static final Pattern RESIDENCE_EXCEPTION = Pattern.compile(
			"다만|(?<![가-힣])단[, ]|예외|제외|거나|고교|고등학교|졸업|공고일|신청일|접수일|기준일|마감일");

	/** 지역 이름이 원문에 모두 있고 주체·기준·기간을 한 가지로 읽을 때만 자동 판정한다. 읽은 값은 그대로 남긴다. */
	public static Residence parseResidence(String rawText, List<String> labels, boolean allResolved) {
		if (rawText == null || rawText.isBlank()) {
			return new Residence(CriterionStatus.UNSUPPORTED, null, null, null, null);
		}
		String text = rawText.replaceAll("\\s+", " ").trim();
		boolean clear = allResolved && !labels.isEmpty() && !RESIDENCE_EXCEPTION.matcher(text).find();

		boolean guardian = GUARDIAN.matcher(text).find();
		boolean both = guardian && APPLICANT.matcher(GUARDIAN.matcher(text).replaceAll("")).find();
		ResidenceSubject subject = both ? null
				: guardian ? ResidenceSubject.GUARDIAN : ResidenceSubject.APPLICANT;
		boolean origin = text.contains("출신") || text.contains("본적");
		ResidenceBasis basis = origin ? ResidenceBasis.ORIGIN
				: text.replace(" ", "").contains("주민등록") ? ResidenceBasis.REGISTERED_ADDRESS
				: text.contains("거주") ? ResidenceBasis.RESIDENCE : null;
		clear &= subject != null && basis != null && !(origin && text.contains("거주"));

		Integer minMonths = null;
		Matcher period = MIN_PERIOD.matcher(text);
		if (period.find()) {
			minMonths = Integer.parseInt(period.group(1)) * (period.group(2).equals("년") ? 12 : 1);
			clear &= !period.find();
		}
		LocalDate since = null;
		int dates = 0;
		Matcher date = DATE.matcher(text);
		while (date.find()) {
			dates++;
			if (date.group(4) != null) {
				since = dateOf(date);
			}
		}
		clear &= dates <= 1 && (dates == 0) == (since == null);
		clear &= namesEveryRegion(text, labels);
		return new Residence(clear ? CriterionStatus.STRUCTURED : CriterionStatus.UNSUPPORTED,
				subject, basis, minMonths, since);
	}

	private static final Pattern LONG_REGION = Pattern.compile(
			"(충청|전라|경상)(북|남)도|(서울|부산|대구|인천|광주|대전|울산|세종|강원|전북|제주)"
					+ "(?:특별자치도|특별자치시|특별시|광역시|도|시)|경기도");

	/** "경상남도"·"경남", "서울특별시"·"서울" 을 같은 표기로 맞춘다. */
	private static String shortRegionNames(String text) {
		return LONG_REGION.matcher(text).replaceAll(match -> match.group(1) != null
				? match.group(1).charAt(0) + match.group(2)
				: match.group(3) != null ? match.group(3) : "경기");
	}

	private static LocalDate dateOf(Matcher date) {
		try {
			return LocalDate.of(Integer.parseInt(date.group(1)), Integer.parseInt(date.group(2)),
					Integer.parseInt(date.group(3)));
		} catch (DateTimeException e) {
			return null;
		}
	}

	/** 원문에 적힌 지역이 하나라도 목록에서 빠지면 그 지역 학생을 잘못 떨어뜨린다. */
	private static boolean namesEveryRegion(String rawText, List<String> labels) {
		String text = shortRegionNames(rawText);
		List<String> names = labels.stream().map(ConditionCriterionParser::shortRegionNames)
				.map(ConditionCriterionParser::compact).toList();
		String compact = compact(text);
		if (!names.stream().allMatch(compact::contains)) {
			return false;
		}
		for (String name : names) {
			// "전남 나주시" 에서 시군구만 목록에 있으면 앞의 시도는 위치 설명이다.
			text = text.replaceAll("[가-힣]{2} (?=" + Pattern.quote(name) + ")", "");
		}
		Matcher token = REGION_TOKEN.matcher(text);
		while (token.find()) {
			String found = token.group();
			if (names.stream().noneMatch(name -> name.contains(found))) {
				return false;
			}
		}
		return true;
	}

	private static String compact(String value) {
		return value.replaceAll("\\s+", "");
	}
}
