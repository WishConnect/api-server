package com.wishconnect.domain.scholarship.eligibility;

import com.wishconnect.domain.common.entity.Major;
import com.wishconnect.domain.common.entity.MajorCategory;
import com.wishconnect.domain.common.entity.Region;
import com.wishconnect.domain.common.entity.School;
import com.wishconnect.domain.scholarship.entity.ConditionNecessity;
import com.wishconnect.domain.scholarship.entity.ConditionOperator;
import com.wishconnect.domain.scholarship.entity.ConditionRef;
import com.wishconnect.domain.scholarship.entity.ConditionType;
import com.wishconnect.domain.scholarship.entity.RecruitmentStatus;
import com.wishconnect.domain.scholarship.entity.Scholarship;
import com.wishconnect.domain.scholarship.entity.ScholarshipCondition;
import com.wishconnect.domain.scholarship.entity.ScholarshipType;
import com.wishconnect.domain.user.entity.UserProfile;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * 자격 판정 테스트가 함께 쓰는 가상 데이터. 실제 회원 정보나 운영 DB 값은 담지 않는다.
 *
 * <p>마감일은 실행 시점 기준 30일 뒤로 둔다. 추천 서비스가 현재 시각을 직접 읽어 평가 시점을
 * 고정할 수 없고, 7일보다 넉넉히 멀어야 마감 임박 가점이 점수에 섞이지 않는다.
 */
final class EligibilityFixtures {

	static final School KONKUK = school(1L, "건국대학교");
	static final School KYUNGHEE = school(2L, "경희대학교");
	static final School HUFS = school(3L, "한국외국어대학교");
	static final School SEOUL_NATIONAL = school(4L, "서울대학교");

	static final Region SEOUL = region(11L, "서울특별시");
	static final Region BUSAN = region(26L, "부산광역시");

	private static final AtomicLong CONDITION_ID = new AtomicLong(10_000);

	private EligibilityFixtures() {
	}

	/** 공고와 그 공고에 저장된 조건 묶음. */
	record Notice(Scholarship scholarship, List<ScholarshipCondition> conditions) {

		Long id() {
			return scholarship.getId();
		}
	}

	static Scholarship scholarship(long id, String title, String provider) {
		return scholarship(id, title, provider, false);
	}

	static Scholarship scholarship(long id, String title, String provider, boolean combined) {
		Scholarship scholarship = Scholarship.builder()
				.title(title)
				.provider(provider)
				.scholarshipType(ScholarshipType.EXTERNAL)
				.recruitmentStatus(RecruitmentStatus.OPEN)
				.applicationEndAt(LocalDateTime.now().plusDays(30))
				.combined(combined)
				.build();
		ReflectionTestUtils.setField(scholarship, "id", id);
		ReflectionTestUtils.setField(scholarship, "createdAt", LocalDateTime.now().minusDays(1));
		return scholarship;
	}

	static Notice notice(Scholarship scholarship, ScholarshipCondition... conditions) {
		return new Notice(scholarship, List.of(conditions));
	}

	/** 수치도 참조도 없이 원문만 있는 조건. */
	static ScholarshipCondition condition(Scholarship scholarship, ConditionType type,
			ConditionNecessity necessity, String text) {
		return condition(scholarship, type, necessity, text, ConditionOperator.EQ, null, null);
	}

	static ScholarshipCondition condition(Scholarship scholarship, ConditionType type,
			ConditionNecessity necessity, String text, ConditionOperator operator,
			Integer value, Integer max, ConditionRef... refs) {
		ScholarshipCondition condition = ScholarshipCondition.builder()
				.scholarship(scholarship)
				.conditionType(type)
				.necessity(necessity)
				.operator(operator)
				.valueInt(value)
				.valueIntMax(max)
				.valueString(text)
				.autoExtracted(true)
				.build();
		condition.applyRefs(List.of(refs));
		ReflectionTestUtils.setField(condition, "id", CONDITION_ID.incrementAndGet());
		return condition;
	}

	/** 평점 3.0 이상. 저장 규약에 따라 100배 정수로 둔다. */
	static ScholarshipCondition requiredGpa(Scholarship scholarship, String text) {
		return condition(scholarship, ConditionType.ACADEMIC_CRITERIA, ConditionNecessity.REQUIRED,
				text, ConditionOperator.GTE, 300, null);
	}

	static ScholarshipCondition requiredIncome(Scholarship scholarship) {
		return condition(scholarship, ConditionType.INCOME_CRITERIA, ConditionNecessity.REQUIRED,
				"소득 8분위 이하", ConditionOperator.LTE, 8, null);
	}

	static Major major(String name, MajorCategory category) {
		return Major.builder().id(100L).name(name).category(category).build();
	}

	static BigDecimal gpa(String value) {
		return new BigDecimal(value);
	}

	// ---------- 이슈 #226 운영 사례 ----------

	/** 이슈의 재현 프로필: 건국대·공학계열, 거주지·소득 미입력. 학과명과 평점은 이슈에 없어 가정이다. */
	static UserProfile issueProfile() {
		return UserProfile.builder()
				.school(KONKUK)
				.major(major("컴퓨터공학부", MajorCategory.ENGINEERING))
				.cumulativeGpa(gpa("3.80"))
				.build();
	}

	/**
	 * #1873 한국외대 TESOL영어학 제자사랑.
	 *
	 * <p>이슈에 있는 사실: 원문 대상은 한국외대 영어통번역학부 TESOL영어학 전공자·전공예정자이고,
	 * 필수 전공 조건이 건국대 공학계열 프로필에 MATCH 로 나왔다.
	 * <p>가정: 운영기관 표기, 학교 연결이 비어 있음, 전공 참조가 공학계열로 저장됨
	 * (현재 코드에서 MATCH 가 나오려면 참조에 공학계열이 있어야 한다).
	 */
	static Notice notice1873() {
		Scholarship scholarship = scholarship(1873L, "한국외대 TESOL영어학 제자사랑", "TESOL영어학 제자사랑");
		return notice(scholarship, condition(scholarship, ConditionType.MAJOR_FIELD,
				ConditionNecessity.REQUIRED, "영어통번역학부 소속 TESOL영어학 전공자 및 전공예정자",
				ConditionOperator.EQ, null, null, ConditionRef.ofCode(MajorCategory.ENGINEERING.name())));
	}

	/**
	 * #1831 한국외대 민주동문회.
	 *
	 * <p>이슈에 있는 사실: 저장된 조건에 성적과 "2026-2학기 재학생" 이 있고 한국외대 소속 조건은 없다.
	 * <p>가정: 운영기관 표기, 학교 연결이 비어 있음, 성적 기준값 3.0, 재학생 조건의 유형(GRADE_LEVEL)과
	 * 두 조건 모두 필수라는 점. 원문 마감(2026-11-16 13시)은 상대 날짜로 대신한다.
	 */
	static Notice notice1831() {
		Scholarship scholarship = scholarship(1831L, "한국외대 민주동문회 장학생 모집", "한국외대 민주동문회");
		return notice(scholarship,
				requiredGpa(scholarship, "평점 3.0 이상"),
				condition(scholarship, ConditionType.GRADE_LEVEL, ConditionNecessity.REQUIRED,
						"2026-2학기 재학생"));
	}

	/**
	 * #1794 거창군 지역출신 대학생 등록금 지원.
	 *
	 * <p>이슈에 있는 사실: 필수 조건 5개 중 성적만 MATCH, 지역을 포함한 나머지 4개는 UNKNOWN.
	 * <p>가정: 운영기관 표기, 모든 조건의 문구, 성적 기준값 3.0, 지역·성적 외 세 조건의 유형.
	 */
	static Notice notice1794() {
		Scholarship scholarship = scholarship(1794L, "거창군 지역출신 대학생 등록금 지원", "거창군");
		return notice(scholarship,
				requiredGpa(scholarship, "평점 3.0 이상"),
				condition(scholarship, ConditionType.REGION_RESIDENCY, ConditionNecessity.REQUIRED,
						"거창군 지역 출신"),
				requiredIncome(scholarship),
				condition(scholarship, ConditionType.SPECIFIC_QUALIFICATION, ConditionNecessity.REQUIRED,
						"특정 자격 해당자"),
				condition(scholarship, ConditionType.RESTRICTION, ConditionNecessity.REQUIRED,
						"다른 등록금 지원과 중복 수혜 불가"));
	}

	static List<ScholarshipCondition> allConditions(List<Notice> notices) {
		List<ScholarshipCondition> all = new ArrayList<>();
		notices.forEach(notice -> all.addAll(notice.conditions()));
		return all;
	}

	private static School school(long id, String name) {
		return School.builder().id(id).name(name).build();
	}

	private static Region region(long id, String name) {
		return Region.builder().id(id).name(name).build();
	}
}
