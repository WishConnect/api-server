package com.wishconnect.domain.scholarship.dto;

import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.AcademicPeriod;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.Metric;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.ResidenceBasis;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.ResidenceSubject;
import com.wishconnect.domain.scholarship.entity.CriterionStatus;
import com.wishconnect.domain.scholarship.entity.ScholarshipCondition;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Positive;
import java.math.BigDecimal;
import java.time.LocalDate;

/** 조건의 단위와 비교 기준. 관리자 조회·수정 요청·감사 기록이 같은 모양을 쓴다. */
@Schema(description = """
		조건의 단위와 비교 기준. 원문에 없는 값은 비워 둔다.
		수정 요청에서 생략하면 내용이 같은 기존 조건의 값을 이어받는다.""")
public record ConditionCriterionData(
		@Schema(description = "STRUCTURED 자동 판정 가능 / UNSUPPORTED 자동 판정 불가 / null 단위 미확인")
		CriterionStatus status,
		@Schema(description = "수치 단위. 평점(GPA)의 valueInt 는 100배, 학년(GRADE_YEAR)은 학기로 환산한 값이다")
		Metric metric,
		AcademicPeriod academicPeriod,
		@Schema(description = "평점 만점(4.5 등)") @Positive @Digits(integer = 2, fraction = 2) BigDecimal gpaScale,
		ResidenceSubject residenceSubject,
		ResidenceBasis residenceBasis,
		@Schema(description = "연속 거주 개월 수") @Positive Integer residenceMinMonths,
		@Schema(description = "이 날짜 또는 그 전부터 계속 거주") LocalDate residenceSince
) {

	/** 단위를 알 수 없는 조건. */
	public static final ConditionCriterionData UNKNOWN =
			new ConditionCriterionData(null, null, null, null, null, null, null, null);

	public ConditionCriterionData {
		if (gpaScale != null) {
			// DB 는 4.50, 화면은 4.5 로 준다. 같은 값이 바뀐 것으로 보이지 않게 맞춘다.
			gpaScale = gpaScale.stripTrailingZeros();
			gpaScale = gpaScale.scale() < 0 ? gpaScale.setScale(0) : gpaScale;
		}
	}

	public static ConditionCriterionData of(ScholarshipCondition value) {
		return new ConditionCriterionData(value.getCriterionStatus(), value.getMetric(), value.getAcademicPeriod(),
				value.getGpaScale(), value.getResidenceSubject(), value.getResidenceBasis(),
				value.getResidenceMinMonths(), value.getResidenceSince());
	}
}
