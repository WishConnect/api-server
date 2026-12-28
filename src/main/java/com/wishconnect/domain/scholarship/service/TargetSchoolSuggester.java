package com.wishconnect.domain.scholarship.service;

import com.wishconnect.domain.common.entity.School;
import com.wishconnect.domain.common.service.SchoolResolver;
import com.wishconnect.domain.scholarship.dto.AdminScholarshipDetailResponse.SchoolData;
import com.wishconnect.domain.scholarship.dto.AdminScholarshipDetailResponse.TargetSchoolSuggestion;
import com.wishconnect.domain.scholarship.entity.Scholarship;
import com.wishconnect.domain.scholarship.entity.ScholarshipType;
import com.wishconnect.domain.scholarship.entity.TargetSchoolScope;
import com.wishconnect.domain.scholarship.util.PostingSchools;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 교내 공고의 대상 학교로 게시 대학을 <b>제안만</b> 한다.
 *
 * <p>교내 공고는 자기 학교 학생이 대상이라는 말을 생략하곤 한다. 자동으로 확정하지 않고 검수 화면에 보여 주며,
 * 관리자가 저장하기 전까지 대상 학교는 미확인이다.
 */
@Component
@RequiredArgsConstructor
public class TargetSchoolSuggester {

	/** 외부 재단 공고도 대학 게시판에 올라온다. 유형이 교내로 잘못 분류돼도 제안하지 않는다. */
	private static final Pattern OUTSIDE_FUNDER = Pattern.compile("재단|장학회");

	private final SchoolResolver schoolResolver;

	/** @return 제안할 것이 없으면 null */
	public TargetSchoolSuggestion suggest(Scholarship scholarship) {
		if (scholarship.getTargetSchoolScope() != TargetSchoolScope.UNKNOWN
				|| scholarship.getScholarshipType() == null
				|| scholarship.getScholarshipType() == ScholarshipType.EXTERNAL
				|| OUTSIDE_FUNDER.matcher((scholarship.getTitle() + " " + scholarship.getProvider())
						.replace("한국장학재단", "")).find()) {
			return null;
		}
		// 게시 대학 칸이 생기기 전에 수집한 공고는 출처로 찾는다.
		School school = scholarship.getPostingSchool() != null ? scholarship.getPostingSchool()
				: schoolResolver.byName(PostingSchools.nameOf(scholarship.getPrimarySource()));
		return school == null ? null : new TargetSchoolSuggestion(new SchoolData(school.getId(), school.getName()),
				"[관리자 확인] 원문에 대상 학교 문구 없음. " + school.getName() + " 게시판의 교내 공고로 확인");
	}
}
