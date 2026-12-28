package com.wishconnect.domain.scholarship.eligibility;

import com.wishconnect.domain.scholarship.entity.ConditionNecessity;
import com.wishconnect.domain.scholarship.entity.ConditionScope;
import com.wishconnect.domain.scholarship.entity.ConditionType;
import com.wishconnect.domain.scholarship.entity.Scholarship;
import com.wishconnect.domain.scholarship.entity.ScholarshipCondition;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

/** 저장된 조건을 전형별로 나눈다. 변환기와 관리자 검수가 같은 기준을 쓰도록 한 곳에 둔다. */
public final class ConditionRoutes {

	private ConditionRoutes() {
	}

	/** 공통 조건만으로 판정하면 안 되는 공고. 통합 공고이거나 전형별 조건이 하나라도 있다. */
	public static boolean isRouted(Scholarship scholarship, List<ScholarshipCondition> rows) {
		return scholarship.isCombined()
				|| rows.stream().anyMatch(row -> row.getRouteScope() == ConditionScope.ROUTE);
	}

	/** 전형 번호 순서로 묶은 전형별 조건. 공통과 전형 미확인 조건은 빠진다. */
	static Map<Integer, List<ScholarshipCondition>> byNumber(List<ScholarshipCondition> rows) {
		return rows.stream().filter(row -> row.getRouteScope() == ConditionScope.ROUTE)
				.collect(Collectors.groupingBy(ScholarshipCondition::getRouteNumber, TreeMap::new,
						Collectors.toList()));
	}

	/** 전형별로 판정할 수 없는 이유. 비어 있어야 전형을 확정할 수 있다. */
	public static List<String> problems(List<ScholarshipCondition> rows) {
		List<String> problems = new ArrayList<>();
		if (rows.stream().anyMatch(row -> row.getRouteScope() == null)) {
			problems.add("전형 미확인 조건이 있습니다. 조건마다 공통인지 어느 전형의 조건인지 고르세요.");
		}
		Map<Integer, List<ScholarshipCondition>> routes = byNumber(rows);
		if (routes.size() < 2) {
			// 하나뿐이면 원문의 다른 전형이 빠졌다는 뜻이다. 그대로 판정하면 그 전형의 대상자를 떨어뜨린다.
			problems.add("전형이 두 개 이상 있어야 합니다. 원문의 전형을 모두 넣거나, 장학금이 하나뿐이면 통합 공고 표시와 전형 구분을 지우세요.");
		}
		routes.forEach((number, conditions) -> {
			if (conditions.stream().noneMatch(row -> necessityOf(row) == ConditionNecessity.REQUIRED)) {
				problems.add("전형 " + number + "(" + conditions.get(0).getRouteName()
						+ ")에 필수 조건이 없습니다. 원문을 확인해 필수 조건을 추가하세요.");
			}
		});
		return problems;
	}

	/** 지원 성격은 자격이 아니라서 언제나 우대다. */
	static ConditionNecessity necessityOf(ScholarshipCondition row) {
		return row.getConditionType() == ConditionType.FINANCIAL_AID_TYPE
				? ConditionNecessity.PREFERRED : row.getNecessity();
	}
}
