package com.wishconnect.domain.scholarship.util;

import com.wishconnect.domain.scholarship.entity.ConditionOperator;
import com.wishconnect.domain.scholarship.entity.ConditionType;
import java.util.Optional;

/*
조건 원문(valueString)에서 정규식으로 수치 기준을 추출하는 룰 기반 정제기입니다.
LLM 없이 동작하며, 정형 패턴만 확실하게 추출하고 애매하면 건드리지 않습니다(추측 금지).
규약은 LLM 추출과 동일: 평점은 100배 정수(4.5 만점), 소득은 분위(1~10), 학년/학기는 학기 단위(1~12).
 */
public final class ConditionRuleParser {

	private ConditionRuleParser() {
	}

	public record Extracted(ConditionOperator operator, Integer valueInt, Integer valueIntMax) {
	}

	public static Optional<Extracted> parse(ConditionType type, String rawText) {
		if (rawText == null || rawText.isBlank()) {
			return Optional.empty();
		}
		// 단위와 비교 방식을 읽는 규칙은 한 곳에만 둔다. LLM 경로와 "N학년 이상" 의 뜻이 갈리던 원인이었다.
		return ConditionCriterionParser.parseNumeric(type, rawText, false).stream()
				.filter(numeric -> numeric.value() != null)
				.findFirst()
				.map(numeric -> new Extracted(numeric.operator(), numeric.value(), numeric.max()));
	}
}
