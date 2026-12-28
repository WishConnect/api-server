package com.wishconnect.domain.scholarship.service;

import com.wishconnect.domain.common.entity.School;
import com.wishconnect.domain.common.service.SchoolResolver;
import com.wishconnect.domain.scholarship.dto.ParsedNotice;
import com.wishconnect.domain.scholarship.entity.ConditionType;
import com.wishconnect.domain.scholarship.entity.TargetSchoolScope;
import com.wishconnect.domain.scholarship.util.ConditionCriterionParser;
import com.wishconnect.domain.scholarship.util.UnivNoticeLlmParser;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 모델이 고른 대상 학교를 원문으로 다시 확인한다.
 *
 * <p>정해 둔 표현과 맞을 때만 확정하고 나머지는 {@link TargetSchoolScope#UNKNOWN} 으로 둔다.
 * 잘못 확정한 학교는 자격 있는 학생을 조용히 떨어뜨리지만, 미확인은 관리자가 고칠 수 있다.
 */
final class TargetSchoolExtractor {

	record Result(TargetSchoolScope scope, List<School> schools, String evidence) {
		static final Result UNKNOWN = new Result(TargetSchoolScope.UNKNOWN, List.of(), null);
	}

	/** 학교 이름 대신 쓰는 자리표시. */
	private static final String MARK = "§";
	private static final Pattern SCHOOL_NAME = Pattern.compile(
			"[가-힣]{2,}대학교(?: ?\\([가-힣A-Za-z ]{1,10}\\))?(?: ?[가-힣A-Za-z]{2,6} ?캠퍼스)?");
	/** 게시 대학을 가리키는 말. */
	private static final Pattern SELF = Pattern.compile("본교|우리 ?대학교?|본 ?대학교?");
	private static final Pattern BETWEEN_SCHOOLS = Pattern.compile(
			MARK + "(?:[ ,·/]|및|와|과|또는|혹은)+(?=" + MARK + ")");
	/** 학교 바로 뒤에 그 학교 학생이라는 말이 이어지는지. 부서·건물 이름은 학생으로 보지 않는다. */
	private static final Pattern STUDENT_AFTER = Pattern.compile(
			MARK + "(?:[ ,·/()의에]|현재|학부|정규학기|[1-6] ?학년|이상|(?:19|20)\\d{2}학년도|[12] ?학기)*"
					+ "(?:재학|재적|소속|학부생|대학원생|신입생|입학"
					+ "|학생(?! ?(?:지원|복지|회관|처|팀|과|회|상담|서비스|행정))"
					+ "|[가-힣]{2,12}(?:학과|학부|전공)(?! ?(?:사무실|행정실|조교|장|교수)))");
	private static final Pattern NOT_A_LIMIT = Pattern.compile(
			"또는|혹은|거나|제외|외의|이외|우대|우선|가산|협약|제휴|추천|" + MARK + " ?(?:등|외)(?![가-힣])|타 ?대학|타교|무관");

	private static final Pattern WHOLE_COUNTRY = Pattern.compile("(?:전국|국내) ?(?:소재)? ?(?:의|에)? ?");
	private static final Pattern NATIONWIDE = Pattern.compile(
			"(?:전국|국내)[^.\\n]{0,15}(?:대학생|대학교?[^.\\n]{0,12}(?:재학|재적|학생|소속))");
	private static final Pattern PARTIAL = Pattern.compile(
			"(?:소재|지역|권역|관내|도내)[^.\\n]{0,12}대학|대학[^.\\n]{0,6}소재|수도권|비수도권|지방대"
					+ "|국[·․,/ ]?공립|국립대|공립대|사립대|전문대|[234] ?년제|(?:협약|회원|지정|제휴|참여) ?대학");
	private static final Pattern KOSAF_SCHOOL_KIND = Pattern.compile("(?m)^대학 구분 : .*$");
	private static final Pattern OUTSIDE_FUNDER = Pattern.compile("재단|장학회");

	private static final Pattern DEPARTMENT = Pattern.compile("[가-힣]{2,}(?:학과|학부|전공|계열)");
	private static final Pattern GRADE = Pattern.compile("\\d ?학년(?!도)|신입생|\\d ?학기 ?(?:이상|이하|이내)");
	private static final Pattern GRADUATE = Pattern.compile("대학원|학부생|석사|박사");

	private TargetSchoolExtractor() {
	}

	/**
	 * @param postingSchool 공고가 올라온 대학. "본교"가 어디인지 알 때만 쓴다. 모르면 null
	 */
	static Result extract(ParsedNotice notice, String body, String title, School postingSchool,
			SchoolResolver resolver) {
		String evidence = notice.targetSchoolEvidence() == null ? ""
				: notice.targetSchoolEvidence().replaceAll("\\s+", " ").trim();
		// 공공데이터 "대학구분"(4년제 등)은 학교 종류일 뿐 어느 대학인지의 근거가 아니다.
		String source = KOSAF_SCHOOL_KIND.matcher(body).replaceAll("") + "\n" + (title == null ? "" : title);
		// 통합 공고의 학교 문구는 여러 장학금 중 하나의 조건일 수 있다.
		if (Boolean.TRUE.equals(notice.combined()) || !UnivNoticeLlmParser.isEvidenceGrounded(evidence, source)
				|| ConditionCriterionParser.isCutFromAlternative(evidence, source)) {
			return Result.UNKNOWN;
		}
		TargetSchoolScope scope;
		try {
			scope = TargetSchoolScope.valueOf(String.valueOf(notice.targetSchoolScope()).trim());
		} catch (IllegalArgumentException e) {
			return Result.UNKNOWN;
		}
		return switch (scope) {
			case UNKNOWN -> Result.UNKNOWN;
			case SPECIFIC -> specific(notice, evidence, source, postingSchool, resolver);
			case PARTIAL -> isPartial(evidence) ? new Result(scope, List.of(), evidence) : Result.UNKNOWN;
			case NATIONWIDE -> NATIONWIDE.matcher(evidence).find() && !isPartial(evidence)
					&& !SCHOOL_NAME.matcher(evidence).find() && !NOT_A_LIMIT.matcher(evidence).find()
					? new Result(scope, List.of(), evidence) : Result.UNKNOWN;
		};
	}

	/** 대상 학교 문장에 학과·학년도 적혀 있는데 그 조건이 따로 저장되지 않았는지. */
	static boolean hasUnstoredLimit(Result target, Set<ConditionType> storedTypes) {
		String evidence = target.evidence() == null ? "" : target.evidence();
		return (DEPARTMENT.matcher(evidence).find() && !storedTypes.contains(ConditionType.MAJOR_FIELD))
				|| (GRADE.matcher(evidence).find() && !storedTypes.contains(ConditionType.GRADE_LEVEL))
				|| (GRADUATE.matcher(evidence).find() && !storedTypes.contains(ConditionType.UNIVERSITY_TYPE)
						&& !storedTypes.contains(ConditionType.GRADE_LEVEL));
	}

	private static boolean isPartial(String evidence) {
		return PARTIAL.matcher(WHOLE_COUNTRY.matcher(evidence).replaceAll(" ")).find();
	}

	private static Result specific(ParsedNotice notice, String evidence, String source, School postingSchool,
			SchoolResolver resolver) {
		// 짧은 이름이 긴 이름의 일부를 먼저 바꾸지 않게 긴 것부터 본다.
		List<String> names = notice.safeTargetSchoolNames().stream().filter(Objects::nonNull).map(String::trim)
				.filter(name -> !name.isEmpty() && !SELF.matcher(name).matches()).distinct()
				.sorted((a, b) -> b.length() - a.length()).toList();
		Map<Long, School> schools = new LinkedHashMap<>();
		String marked = evidence;
		boolean self = SELF.matcher(evidence).find();

		List<String> written = new ArrayList<>();
		Matcher mention = SCHOOL_NAME.matcher(evidence);
		while (mention.find()) {
			if (!SELF.matcher(mention.group()).find()) {
				written.add(mention.group());
			}
		}
		for (String name : written) {
			School school = resolver.byNoticeName(name);
			if (school == null) {
				return Result.UNKNOWN;
			}
			schools.put(school.getId(), school);
			marked = marked.replace(name, MARK);
		}
		for (String name : names) {
			School school = resolver.byNoticeName(name);
			if (school == null) {
				return Result.UNKNOWN;
			}
			if (schools.containsKey(school.getId())) {
				continue;
			}
			if (marked.contains(name)) {
				// "건국대"처럼 줄여 쓴 이름.
				marked = marked.replaceAll(Pattern.quote(name) + "(?:학교)?", MARK);
				schools.put(school.getId(), school);
			} else if (!self || postingSchool == null || !school.getId().equals(postingSchool.getId())) {
				return Result.UNKNOWN;
			}
		}
		if (self) {
			if (!isIssuedByPostingSchool(notice, source, postingSchool, resolver)) {
				return Result.UNKNOWN;
			}
			schools.put(postingSchool.getId(), postingSchool);
			marked = SELF.matcher(marked).replaceAll(MARK);
		}
		// 이름을 나열한 뒤 한 번만 "재학생"이라고 쓰므로 나열을 하나로 접는다.
		String folded = BETWEEN_SCHOOLS.matcher(marked).replaceAll("");
		if (schools.isEmpty() || NOT_A_LIMIT.matcher(folded).find()
				|| !everySchoolHasStudents(folded)) {
			return Result.UNKNOWN;
		}
		return new Result(TargetSchoolScope.SPECIFIC, List.copyOf(schools.values()), evidence);
	}

	private static boolean everySchoolHasStudents(String folded) {
		long marks = folded.chars().filter(c -> c == MARK.charAt(0)).count();
		return marks > 0 && STUDENT_AFTER.matcher(folded).results().count() == marks;
	}

	/** "본교"는 글쓴이의 학교다. 게시 대학이 직접 낸 공고라는 근거가 모두 있을 때만 그 대학으로 본다. */
	private static boolean isIssuedByPostingSchool(ParsedNotice notice, String source, School postingSchool,
			SchoolResolver resolver) {
		if (postingSchool == null || "EXTERNAL".equals(notice.scholarshipType())) {
			return false;
		}
		School provider = resolver.byName(notice.provider());
		if (provider == null || !provider.getId().equals(postingSchool.getId())) {
			return false;
		}
		String name = Pattern.quote(postingSchool.getName());
		boolean signed = Pattern.compile(name + " ?(?:총장|[가-힣· ]{0,12}(?:처|팀|과|센터|지원실|본부)(?![가-힣]))")
				.matcher(source).find();
		return signed && !OUTSIDE_FUNDER.matcher(source.replace("한국장학재단", "")).find();
	}
}
