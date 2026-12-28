package com.wishconnect.domain.scholarship.service;

import com.wishconnect.domain.scholarship.entity.ConditionNecessity;
import com.wishconnect.domain.scholarship.entity.ConditionOperator;
import com.wishconnect.domain.scholarship.entity.ConditionRef;
import com.wishconnect.domain.scholarship.entity.ConditionType;
import com.wishconnect.domain.scholarship.entity.CriterionStatus;
import com.wishconnect.domain.scholarship.entity.Scholarship;
import com.wishconnect.domain.scholarship.entity.ScholarshipCondition;
import com.wishconnect.domain.scholarship.util.ConditionCriterionParser;
import java.util.List;
import java.util.Set;

/**
 * 조건 원문을 새 형식의 행으로 만든다. 대학공지·공공데이터·거주 보완이 같은 규칙을 쓰도록 한 곳에 모았다.
 */
public final class StructuredConditionFactory {

	private StructuredConditionFactory() {
	}

	/**
	 * 대조할 마스터가 없는 원문. 참조는 {@link #applyReferences} 로 나중에 채운다.
	 *
	 * @param wholeText 원문 전체가 이 조건 하나를 설명하는 칸인지
	 */
	public static List<ScholarshipCondition> create(Scholarship scholarship, ConditionType type, String text,
			ConditionNecessity necessity, boolean autoExtracted, boolean wholeText) {
		return switch (type) {
			case INCOME_CRITERIA, ACADEMIC_CRITERIA, GRADE_LEVEL ->
					// 한 문장에 평점과 이수학점이 함께 있으면 단위가 다르므로 행을 나눈다.
					ConditionCriterionParser.parseNumeric(type, text, wholeText).stream().map(numeric -> {
						ScholarshipCondition condition = base(scholarship, type, text, necessity, autoExtracted);
						applyNumeric(condition, numeric);
						return condition;
					}).toList();
			default -> {
				ScholarshipCondition condition = base(scholarship, type, text, necessity, autoExtracted);
				applyReferences(condition, List.of(), Set.of(), false);
				yield List.of(condition);
			}
		};
	}

	/** 참조를 채우고, 원문 전체를 옮겼는지 다시 판단한다. */
	public static void applyReferences(ScholarshipCondition condition, List<String> labels, Set<ConditionRef> refs,
			boolean allResolved) {
		condition.applyRefs(refs);
		if (condition.getConditionType() == ConditionType.REGION_RESIDENCY) {
			ConditionCriterionParser.Residence residence =
					ConditionCriterionParser.parseResidence(condition.getValueString(), labels, allResolved);
			condition.applyResidence(residence.status(), residence.subject(), residence.basis(),
					residence.minMonths(), residence.since());
			return;
		}
		condition.changeCriterionStatus(ConditionCriterionParser.membershipStatus(
				condition.getConditionType(), condition.getValueString(), labels, allResolved));
	}

	public static void applyNumeric(ScholarshipCondition condition, ConditionCriterionParser.Numeric numeric) {
		condition.applyNumeric(numeric.status(), numeric.metric(), numeric.operator(), numeric.value(),
				numeric.max(), numeric.period(), numeric.gpaScale());
	}

	/** 인용문이 앞뒤 문맥 없이 잘렸을 때처럼 읽은 값을 믿을 수 없으면 자동 판정에서 뺀다. */
	public static void markUnsupported(ScholarshipCondition condition) {
		condition.changeCriterionStatus(CriterionStatus.UNSUPPORTED);
	}

	private static ScholarshipCondition base(Scholarship scholarship, ConditionType type, String text,
			ConditionNecessity necessity, boolean autoExtracted) {
		return ScholarshipCondition.builder()
				.scholarship(scholarship)
				.conditionType(type)
				.necessity(necessity)
				.operator(ConditionOperator.EQ)
				.valueString(text)
				.autoExtracted(autoExtracted)
				.build();
	}
}
