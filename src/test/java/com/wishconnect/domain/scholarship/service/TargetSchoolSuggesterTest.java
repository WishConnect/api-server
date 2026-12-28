package com.wishconnect.domain.scholarship.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

import com.wishconnect.domain.common.entity.School;
import com.wishconnect.domain.common.service.SchoolResolver;
import com.wishconnect.domain.scholarship.entity.Scholarship;
import com.wishconnect.domain.scholarship.entity.ScholarshipType;
import com.wishconnect.domain.scholarship.entity.TargetSchoolScope;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class TargetSchoolSuggesterTest {

	private final School konkuk = School.builder().id(1L).name("건국대학교").build();
	private final SchoolResolver resolver = mock(SchoolResolver.class);
	private final TargetSchoolSuggester suggester = new TargetSchoolSuggester(resolver);

	@BeforeEach
	void setUp() {
		given(resolver.byName(any())).willAnswer(call -> "건국대학교".equals(call.getArgument(0)) ? konkuk : null);
	}

	private Scholarship notice(String title, String provider, ScholarshipType type, String source) {
		return Scholarship.builder().title(title).provider(provider).scholarshipType(type).primarySource(source).build();
	}

	@Test
	@DisplayName("교내·근로 공고면 게시 대학을 제안하지만 저장된 값은 바꾸지 않는다")
	void suggestsPostingSchoolWithoutSaving() {
		Scholarship posted = notice("건국희망 장학금(한국장학재단 신청자)", "건국대학교", ScholarshipType.INTERNAL, null);
		posted.assignPostingSchool(konkuk);
		Scholarship old = notice("국가근로장학생 모집", "건국대학교", ScholarshipType.WORK_STUDY, "UNIV_KONKUK");

		for (Scholarship scholarship : List.of(posted, old)) {
			var suggestion = suggester.suggest(scholarship);
			assertThat(suggestion.school().name()).isEqualTo("건국대학교");
			assertThat(suggestion.evidence()).startsWith("[관리자 확인]").contains("건국대학교");
			assertThat(scholarship.getTargetSchoolScope()).isEqualTo(TargetSchoolScope.UNKNOWN);
			assertThat(scholarship.getTargetSchools()).isEmpty();
		}
	}

	@Test
	@DisplayName("외부 재단 공고, 이미 지정된 공고, 게시 대학을 모르는 공고에는 제안하지 않는다")
	void staysSilentOtherwise() {
		Scholarship decided = notice("교내 장학금", "건국대학교", ScholarshipType.INTERNAL, "UNIV_KONKUK");
		decided.changeTargetSchools(TargetSchoolScope.NATIONWIDE, List.of(), "전국 대학생");

		assertThat(List.of(
				notice("장학생 모집", "외부 기관", ScholarshipType.EXTERNAL, "UNIV_KONKUK"),
				notice("부산진구장학회 장학생", "부산진구장학회", ScholarshipType.INTERNAL, "UNIV_KONKUK"),
				notice("교내 장학금", "건국대학교", ScholarshipType.INTERNAL, "MANUAL"),
				decided)).allSatisfy(scholarship -> assertThat(suggester.suggest(scholarship)).isNull());
	}
}
