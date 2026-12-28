package com.wishconnect.domain.scholarship.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.wishconnect.domain.common.entity.School;
import com.wishconnect.domain.common.repository.SchoolRepository;
import com.wishconnect.domain.common.service.SchoolResolver;
import com.wishconnect.domain.scholarship.dto.ParsedNotice;
import com.wishconnect.domain.scholarship.entity.TargetSchoolScope;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.util.ReflectionTestUtils;

class TargetSchoolExtractorTest {

	private static final School KONKUK = school(1L, "건국대학교");
	private static final School KYUNGHEE = school(2L, "경희대학교");
	private static final School HUFS = school(3L, "한국외국어대학교");
	private SchoolResolver resolver;

	private static School school(long id, String name) {
		School school = School.builder().name(name).build();
		ReflectionTestUtils.setField(school, "id", id);
		return school;
	}

	@BeforeEach
	void setUp() {
		SchoolRepository repository = mock(SchoolRepository.class);
		when(repository.findFirstByName(any())).thenReturn(Optional.empty());
		when(repository.findAll()).thenReturn(List.of(KONKUK, KYUNGHEE, HUFS));
		resolver = new SchoolResolver(repository);
	}

	private TargetSchoolExtractor.Result extract(String scope, String evidence, String body, String type,
			String provider, String... names) {
		ParsedNotice notice = new ParsedNotice("장학생 모집", provider, type, null, null, null, null, null, null,
				null, null, null, null, null, null, null, null, null, null, null, null, null,
				scope, Arrays.asList(names), evidence, null, null);
		return TargetSchoolExtractor.extract(notice, body, null, KONKUK, resolver);
	}

	private TargetSchoolExtractor.Result specific(String evidence, String... names) {
		return extract("SPECIFIC", evidence, "지원대상 : " + evidence + "\n", "EXTERNAL", "어느 재단", names);
	}

	@ParameterizedTest
	@ValueSource(strings = {"건국대학교 재학생", "건국대학교에 재학 중인 학생", "건국대학교 2학년 이상 재학생",
			"건국대학교 컴퓨터공학과 학생", "건국대학교 학부 신입생"})
	@DisplayName("학교 이름 뒤에 그 학교 학생이라는 말이 있으면 확정한다")
	void confirms(String evidence) {
		assertThat(specific(evidence, "건국대학교").schools()).containsExactly(KONKUK);
	}

	@Test
	@DisplayName("여러 학교를 나열하면 모두 저장한다")
	void severalSchools() {
		assertThat(specific("건국대학교, 경희대학교 또는 한국외국어대학교 재학생", "건국대학교", "경희대학교", "한국외국어대학교")
				.schools()).containsExactlyInAnyOrder(KONKUK, KYUNGHEE, HUFS);
	}

	@ParameterizedTest
	@ValueSource(strings = {"건국대학교 장학복지팀으로 제출", "건국대학교 학생지원팀 방문 접수", "건국대학교 학생회관 1층",
			"건국대학교 등 협약대학 재학생", "건국대학교 재학생 제외", "건국대학교 재학생 우대", "건국대학교 재학생 또는 지역 주민",
			"건국대학교, 없는대학교 재학생"})
	@DisplayName("부서·건물 이름이거나 다른 대상이 섞이면 확정하지 않는다")
	void refuses(String evidence) {
		assertThat(specific(evidence, "건국대학교").scope()).isEqualTo(TargetSchoolScope.UNKNOWN);
	}

	@Test
	@DisplayName("인용에서 빠진 '또는'이 바로 뒤에 있으면 확정하지 않는다")
	void refusesCutQuote() {
		assertThat(extract("SPECIFIC", "건국대학교 재학생", "대상 : 건국대학교 재학생 또는 졸업생", "INTERNAL", "건국대학교",
				"건국대학교").scope()).isEqualTo(TargetSchoolScope.UNKNOWN);
	}

	@Test
	@DisplayName("원문에 없는 문장은 근거가 아니다")
	void refusesUngrounded() {
		assertThat(extract("SPECIFIC", "건국대학교 재학생", "대상 : 성적 우수자", "INTERNAL", "건국대학교", "건국대학교").scope())
				.isEqualTo(TargetSchoolScope.UNKNOWN);
	}

	@ParameterizedTest(name = "{0} / {1} / {2}")
	@CsvSource({
			"INTERNAL, 건국대학교, 건국대학교 장학복지팀, SPECIFIC",
			"EXTERNAL, 건국대학교, 건국대학교 장학복지팀, UNKNOWN",
			"INTERNAL, 어느 장학재단, 건국대학교 장학복지팀, UNKNOWN",
			"INTERNAL, 건국대학교, 어느 장학재단, UNKNOWN"
	})
	@DisplayName("'본교'는 게시 대학이 직접 낸 공고일 때만 게시 대학이다. 외부 재단 공고는 건국대로 저장하지 않는다")
	void ownSchool(String type, String provider, String signature, TargetSchoolScope expected) {
		assertThat(extract("SPECIFIC", "본교 재학생으로서", "대상 : 본교 재학생으로서 성적 우수자\n" + signature + "\n",
				type, provider).scope()).isEqualTo(expected);
	}

	@ParameterizedTest(name = "{0} {1} → {2}")
	@CsvSource({
			"PARTIAL, 서울 소재 대학 재학생, PARTIAL",
			"PARTIAL, 전국 4년제 대학 재학생, PARTIAL",
			"PARTIAL, 성적이 우수한 재학생, UNKNOWN",
			"NATIONWIDE, 전국 대학생 누구나, NATIONWIDE",
			"NATIONWIDE, 국내 소재 대학 재학생, NATIONWIDE",
			"NATIONWIDE, 전국 4년제 대학 재학생, UNKNOWN",
			"NATIONWIDE, 대학에 재학 중인 학생, UNKNOWN"
	})
	@DisplayName("일부 대학과 전국은 그렇게 적힌 문구가 있을 때만 쓴다")
	void otherScopes(String scope, String evidence, TargetSchoolScope expected) {
		assertThat(extract(scope, evidence, evidence, "EXTERNAL", "어느 재단").scope()).isEqualTo(expected);
	}

	@Test
	@DisplayName("공공데이터의 대학 구분 칸은 대상 학교 범위의 근거가 아니다")
	void kosafSchoolKindIsNotEvidence() {
		assertThat(extract("PARTIAL", "대학 구분 : 4년제(5~6년제포함)", "대학 구분 : 4년제(5~6년제포함)\n성적 기준 : 평점 3.0 이상",
				"EXTERNAL", "어느 재단").scope()).isEqualTo(TargetSchoolScope.UNKNOWN);
	}
}
