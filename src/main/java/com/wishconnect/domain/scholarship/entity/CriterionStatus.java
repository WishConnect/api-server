package com.wishconnect.domain.scholarship.entity;

/**
 * 조건 행을 자동 판정에 쓸 수 있는지. 컬럼이 {@code null} 이면 단위를 저장하지 않던 때의 행이다.
 * 그런 행의 단위는 추정해서 채우지 않는다.
 */
public enum CriterionStatus {
	/** 단위·비교 방식·대상이 원문과 같은 뜻으로 저장됐다. */
	STRUCTURED,
	/** 원문은 남겼지만 자동으로 판정하면 안 된다. 함께 저장된 수치·참조는 원문 전체의 뜻이 아니다. */
	UNSUPPORTED
}
