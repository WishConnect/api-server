package com.wishconnect.domain.scholarship.util;

import java.util.Map;

/**
 * 수집 출처({@code UNIV_*}) → 그 게시판을 운영하는 대학 이름.
 *
 * <p>공고가 <b>어디에 올라왔는지</b>만 말한다. 외부 재단 공고도 대학 게시판에 올라오므로
 * 지원 대상 학교로 쓰지 않는다. 새 대학을 수집하면 여기에도 추가한다.
 */
public final class PostingSchools {

	static final Map<String, String> NAMES = Map.ofEntries(
			Map.entry("UNIV_KONKUK", "건국대학교"),
			Map.entry("UNIV_HALLYM", "한림대학교"),
			Map.entry("UNIV_YONSEI", "연세대학교"),
			Map.entry("UNIV_HUFS", "한국외국어대학교"),
			Map.entry("UNIV_INU", "인천대학교"),
			Map.entry("UNIV_SWU", "서울여자대학교"),
			Map.entry("UNIV_SEJONG", "세종대학교"),
			Map.entry("UNIV_UOS", "서울시립대학교"),
			Map.entry("UNIV_DONGGUK", "동국대학교"),
			Map.entry("UNIV_KOOKMIN", "국민대학교"),
			Map.entry("UNIV_HONGIK", "홍익대학교"),
			Map.entry("UNIV_SSU", "숭실대학교"),
			Map.entry("UNIV_CAU", "중앙대학교"),
			Map.entry("UNIV_HANYANG", "한양대학교"),
			Map.entry("UNIV_KHU", "경희대학교"),
			Map.entry("UNIV_KOREA", "고려대학교"),
			Map.entry("UNIV_SKKU", "성균관대학교"),
			Map.entry("UNIV_SOGANG", "서강대학교"));

	private PostingSchools() {
	}

	/** @return 모르는 출처면 null */
	public static String nameOf(String source) {
		return source == null ? null : NAMES.get(source);
	}
}
