package com.wishconnect.domain.scholarship.entity;

/**
 * 공고가 지원을 받는 대학의 범위. 원문 근거가 있을 때만 {@link #UNKNOWN} 이 아닌 값을 쓴다.
 *
 * <p>게시 대학이나 운영기관으로 추정하지 않는다. 학교 제한 문구가 없다는 이유로 {@link #NATIONWIDE} 를 쓰지도 않는다.
 */
public enum TargetSchoolScope {
	/** 아직 모른다. 기존 행의 기본값이다. */
	UNKNOWN,
	/** 이름이 적힌 학교만. 학교 목록은 {@code scholarship_target_school} 에 있다. */
	SPECIFIC,
	/** "서울 소재 대학", "국공립대", "전문대" 처럼 일부 대학 묶음. 프로필로 자동 판정하지 않는다. */
	PARTIAL,
	/** "전국 대학생" 처럼 모든 대학. */
	NATIONWIDE
}
