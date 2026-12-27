package com.wishconnect.domain.scholarship.util;

import static org.assertj.core.api.Assertions.assertThat;

import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.AcademicPeriod;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.ResidenceBasis;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.ResidenceSubject;
import com.wishconnect.domain.scholarship.entity.ConditionType;
import com.wishconnect.domain.scholarship.entity.CriterionStatus;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class ConditionCriterionParserTest {

	@ParameterizedTest(name = "{1} → {2} {3} {4} {5} {6}")
	@CsvSource(delimiter = '|', nullValues = "-", value = {
			"INCOME_CRITERIA | 학자금 지원구간 8구간 이하 | STRUCTURED | INCOME_BRACKET | LTE | 8 | -",
			"INCOME_CRITERIA | 소득 5분위 미만 | STRUCTURED | INCOME_BRACKET | LTE | 4 | -",
			"INCOME_CRITERIA | 소득분위 0~3분위인 학생 | STRUCTURED | INCOME_BRACKET | LTE | 3 | -",
			"INCOME_CRITERIA | 학자금 지원구간 4~8구간 | UNSUPPORTED | INCOME_BRACKET | LTE | 8 | -",
			"INCOME_CRITERIA | 8구간 이하 또는 차상위계층 | UNSUPPORTED | INCOME_BRACKET | LTE | 8 | -",
			"INCOME_CRITERIA | 기준 중위소득 150% 이하 | UNSUPPORTED | - | - | - | -",
			"ACADEMIC_CRITERIA | 직전학기 평점 3.0 이상 | STRUCTURED | GPA | GTE | 300 | -",
			"ACADEMIC_CRITERIA | 평점 3.0 초과 | UNSUPPORTED | - | - | - | -",
			"ACADEMIC_CRITERIA | 직전학기 12학점 이상 이수 | STRUCTURED | EARNED_CREDITS | GTE | 12 | -",
			"ACADEMIC_CRITERIA | 백분위 80점 이상 | STRUCTURED | PERCENTILE | GTE | 80 | -",
			"ACADEMIC_CRITERIA | 평균 80점 이상 | UNSUPPORTED | - | - | - | -",
			"ACADEMIC_CRITERIA | 평점 3.0 이상(신입생 제외) | UNSUPPORTED | GPA | GTE | 300 | -",
			"GRADE_LEVEL | 2학년 이상 | STRUCTURED | GRADE_YEAR | GTE | 3 | -",
			"GRADE_LEVEL | 2학년 이상 재학생 | STRUCTURED | GRADE_YEAR | GTE | 3 | -",
			"GRADE_LEVEL | 3학년 이하 | STRUCTURED | GRADE_YEAR | LTE | 6 | -",
			"GRADE_LEVEL | 2~4학년 | STRUCTURED | GRADE_YEAR | BETWEEN | 3 | 8",
			"GRADE_LEVEL | 2학년부터 4학년까지 | STRUCTURED | GRADE_YEAR | BETWEEN | 3 | 8",
			"GRADE_LEVEL | 1, 2학년 | STRUCTURED | GRADE_YEAR | BETWEEN | 1 | 4",
			"GRADE_LEVEL | 1, 3학년 | UNSUPPORTED | GRADE_YEAR | BETWEEN | 1 | 6",
			"GRADE_LEVEL | 3학기 이상 | STRUCTURED | SEMESTER | GTE | 3 | -",
			"GRADE_LEVEL | 3학기 이상 이수한 자 | UNSUPPORTED | SEMESTER | GTE | 3 | -",
			"GRADE_LEVEL | 2026학년도 2학기 재학생 | UNSUPPORTED | - | - | - | -",
			"GRADE_LEVEL | 2026학년도 2학기 기준 2학년 이상 | STRUCTURED | GRADE_YEAR | GTE | 3 | -",
			"GRADE_LEVEL | 대학2학기/대학3학기/대학4학기 | STRUCTURED | SEMESTER | BETWEEN | 2 | 4",
			"GRADE_LEVEL | 대학신입생/대학5학기 | UNSUPPORTED | SEMESTER | BETWEEN | 1 | 5",
			"GRADE_LEVEL | 대학7학기/대학8학기이상 | STRUCTURED | SEMESTER | GTE | 7 | -"
	})
	@DisplayName("단위와 비교 방식을 읽고, 수치만으로 뜻이 달라지는 문장은 자동 판정에서 뺀다")
	void numeric(ConditionType type, String text, CriterionStatus status, String metric, String operator,
			Integer value, Integer max) {
		List<ConditionCriterionParser.Numeric> parsed = ConditionCriterionParser.parseNumeric(type, text, true);

		assertThat(parsed).singleElement().satisfies(numeric -> {
			assertThat(numeric.status()).isEqualTo(status);
			assertThat(numeric.metric() == null ? null : numeric.metric().name()).isEqualTo(metric);
			assertThat(numeric.operator() == null ? null : numeric.operator().name()).isEqualTo(operator);
			assertThat(numeric.value()).isEqualTo(value);
			assertThat(numeric.max()).isEqualTo(max);
		});
	}

	@Test
	@DisplayName("만점과 기준 학기는 원문에 있을 때만 남긴다")
	void keepsScaleAndPeriodOnlyWhenWritten() {
		var written = ConditionCriterionParser.parseNumeric(ConditionType.ACADEMIC_CRITERIA,
				"직전학기 평점평균 3.0/4.5 이상", true).get(0);
		assertThat(written.status()).isEqualTo(CriterionStatus.STRUCTURED);
		assertThat(written.gpaScale()).isEqualByComparingTo(new BigDecimal("4.5"));
		assertThat(written.period()).isEqualTo(AcademicPeriod.PREVIOUS_SEMESTER);

		var silent = ConditionCriterionParser.parseNumeric(ConditionType.ACADEMIC_CRITERIA, "평점 3.0 이상", true).get(0);
		assertThat(silent.gpaScale()).isNull();
		assertThat(silent.period()).isNull();
	}

	@Test
	@DisplayName("한 문장의 평점과 이수학점은 각각의 기준으로 나눈다")
	void splitsGpaAndCredits() {
		assertThat(ConditionCriterionParser.parseNumeric(ConditionType.ACADEMIC_CRITERIA,
				"직전학기 12학점 이상 이수하고 평점 3.0 이상인 자", false))
				.extracting(numeric -> numeric.metric().name(), ConditionCriterionParser.Numeric::value)
				.containsExactlyInAnyOrder(org.assertj.core.groups.Tuple.tuple("GPA", 300),
						org.assertj.core.groups.Tuple.tuple("EARNED_CREDITS", 12));
	}

	@Test
	@DisplayName("숫자 뒤에 괄호 설명이 있어도 평점을 읽고, 못 읽은 성적이 남으면 자동 판정하지 않는다")
	void neverSilentlyDropsGpa() {
		assertThat(ConditionCriterionParser.parseNumeric(ConditionType.ACADEMIC_CRITERIA,
				"직전학기 취득학점수가 12학점 이상이고 직전학기 평점이 2.0(취득학점 포기전 평점)이상인 학생", false))
				.allSatisfy(numeric -> assertThat(numeric.status()).isEqualTo(CriterionStatus.STRUCTURED))
				.extracting(numeric -> numeric.metric().name(), ConditionCriterionParser.Numeric::value)
				.containsExactlyInAnyOrder(org.assertj.core.groups.Tuple.tuple("GPA", 200),
						org.assertj.core.groups.Tuple.tuple("EARNED_CREDITS", 12));

		for (String text : List.of("12학점 이상 이수, 평점은 2.0(1회에 한해 1.75 인정) 이상",
				"12학점 이상 이수, 평점 3.0(권장) 이상", "12학점 이상 이수하고 평점 3점 이상")) {
			assertThat(ConditionCriterionParser.parseNumeric(ConditionType.ACADEMIC_CRITERIA, text, false))
					.as(text).allSatisfy(numeric ->
							assertThat(numeric.status()).isEqualTo(CriterionStatus.UNSUPPORTED));
		}
	}

	@Test
	@DisplayName("거주 조건은 주체·기준·기간을 나누고, 하나라도 모르면 자동 판정하지 않는다")
	void residence() {
		assertThat(ConditionCriterionParser.parseResidence("본인이 서울특별시에 1년 이상 거주", List.of("서울"), true))
				.isEqualTo(new ConditionCriterionParser.Residence(CriterionStatus.STRUCTURED,
						ResidenceSubject.APPLICANT, ResidenceBasis.RESIDENCE, 12, null));
		assertThat(ConditionCriterionParser.parseResidence("2025년 1월 1일 이전부터 부모가 서울에 주민등록",
				List.of("서울"), true))
				.isEqualTo(new ConditionCriterionParser.Residence(CriterionStatus.STRUCTURED,
						ResidenceSubject.GUARDIAN, ResidenceBasis.REGISTERED_ADDRESS, null, LocalDate.of(2025, 1, 1)));
		assertThat(ConditionCriterionParser.parseResidence("본인 또는 부모가 서울 거주", List.of("서울"), true).status())
				.isEqualTo(CriterionStatus.UNSUPPORTED);
		assertThat(ConditionCriterionParser.parseResidence("서울, 부산 거주자", List.of("서울"), true).status())
				.isEqualTo(CriterionStatus.UNSUPPORTED);
		assertThat(ConditionCriterionParser.parseResidence("서울 지역 학생", List.of("서울"), true).status())
				.isEqualTo(CriterionStatus.UNSUPPORTED);
	}

	@Test
	@DisplayName("목록 조건은 원문의 대상이 모두 해석됐을 때만 자동 판정한다")
	void membership() {
		assertThat(ConditionCriterionParser.membershipStatus(ConditionType.MAJOR_FIELD, "공학계열, 자연계열",
				List.of("공학계열", "자연계열"), true)).isEqualTo(CriterionStatus.STRUCTURED);
		assertThat(ConditionCriterionParser.membershipStatus(ConditionType.MAJOR_FIELD, "컴퓨터공학과 재학생",
				List.of("공학계열"), true)).isEqualTo(CriterionStatus.UNSUPPORTED);
		assertThat(ConditionCriterionParser.membershipStatus(ConditionType.RESTRICTION, "휴학생 제외",
				List.of("ON_LEAVE"), true)).isEqualTo(CriterionStatus.STRUCTURED);
		assertThat(ConditionCriterionParser.membershipStatus(ConditionType.RESTRICTION, "휴학생 및 타 장학금 수혜자 제외",
				List.of("ON_LEAVE"), true)).isEqualTo(CriterionStatus.UNSUPPORTED);
	}
}
