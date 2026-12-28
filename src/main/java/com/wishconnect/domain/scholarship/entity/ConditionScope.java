package com.wishconnect.domain.scholarship.entity;

/** 통합 공고에서 조건이 어느 전형에 걸리는지. 값이 없으면(null) 전형 미확인이다. */
public enum ConditionScope {
	/** 모든 전형에 공통 */
	COMMON,
	/** 한 전형에만 */
	ROUTE
}
