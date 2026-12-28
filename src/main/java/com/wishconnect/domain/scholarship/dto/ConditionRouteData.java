package com.wishconnect.domain.scholarship.dto;

import com.wishconnect.domain.scholarship.entity.ConditionScope;
import com.wishconnect.domain.scholarship.entity.ScholarshipCondition;
import io.swagger.v3.oas.annotations.media.Schema;

/** 통합 공고에서 조건이 걸리는 전형. 관리자 조회·수정 요청·감사 기록이 같은 모양을 쓴다. */
@Schema(description = """
		통합 공고에서 조건이 걸리는 전형. 모르면 비워 둔다.
		수정 요청에서 생략하면 내용이 같은 기존 조건의 값을 이어받는다.""")
public record ConditionRouteData(
		@Schema(description = "COMMON 모든 전형 공통 / ROUTE 한 전형에만 / null 전형 미확인")
		ConditionScope scope,
		@Schema(description = "전형 번호(1부터). 번호가 같으면 같은 전형이다. ROUTE 일 때만 넣는다") Integer number,
		@Schema(description = "원문에 적힌 전형(장학금) 이름. ROUTE 일 때만 넣는다") String name
) {

	/** {@code scholarship_condition.route_name} 길이. */
	public static final int MAX_NAME_LENGTH = 200;

	/** 어느 전형의 조건인지 모른다. */
	public static final ConditionRouteData UNKNOWN = new ConditionRouteData(null, null, null);
	public static final ConditionRouteData COMMON = new ConditionRouteData(ConditionScope.COMMON, null, null);

	public ConditionRouteData {
		name = name == null || name.isBlank() ? null : name.replaceAll("\\s+", " ").trim();
	}

	public static ConditionRouteData route(int number, String name) {
		return new ConditionRouteData(ConditionScope.ROUTE, number, name);
	}

	public static ConditionRouteData of(ScholarshipCondition value) {
		return new ConditionRouteData(value.getRouteScope(), value.getRouteNumber(), value.getRouteName());
	}
}
