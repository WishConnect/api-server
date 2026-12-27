package com.wishconnect.domain.scholarship.eligibility;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.wishconnect.domain.application.client.LlmClient;
import com.wishconnect.domain.application.config.LlmProperties;
import com.wishconnect.domain.common.repository.SchoolRepository;
import com.wishconnect.domain.common.service.ImageStorageService;
import com.wishconnect.domain.common.service.RegionResolver;
import com.wishconnect.domain.common.service.SchoolResolver;
import com.wishconnect.domain.scholarship.entity.ParseStatus;
import com.wishconnect.domain.scholarship.entity.RawScholarship;
import com.wishconnect.domain.scholarship.entity.Scholarship;
import com.wishconnect.domain.scholarship.entity.TargetSchoolScope;
import com.wishconnect.domain.scholarship.repository.NoticeParseLogRepository;
import com.wishconnect.domain.scholarship.repository.RawScholarshipRepository;
import com.wishconnect.domain.scholarship.repository.ScholarshipConditionRepository;
import com.wishconnect.domain.scholarship.repository.ScholarshipDocumentRepository;
import com.wishconnect.domain.scholarship.repository.ScholarshipRepository;
import com.wishconnect.domain.scholarship.service.ConditionRefResolver;
import com.wishconnect.domain.scholarship.service.CrawledScholarshipTimelineService;
import com.wishconnect.domain.scholarship.service.UnivNoticeLlmParsingService;
import com.wishconnect.domain.scholarship.util.TemporalCandidateParser;
import com.wishconnect.domain.scholarship.util.UnivNoticeLlmParser;
import com.wishconnect.domain.user.repository.FamilyTypeRepository;
import com.wishconnect.domain.user.repository.InterestRepository;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.data.domain.Pageable;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * 이슈 #226 회귀 — 학교 연결.
 *
 * <p>대상 학교는 운영기관 이름이 아니라 원문의 "건국대학교 재학생" 같은 문장으로만 확정한다.
 */
class SchoolLinkRegressionTest {

	@ParameterizedTest
	@ValueSource(strings = {"건국대학교 장학복지팀", "건국대학교 총동문회", "건국대학교"})
	@DisplayName("운영기관 표기와 상관없이 원문의 '건국대학교 재학생'으로 대상 학교를 건국대로 확정한다")
	void targetSchoolComesFromEvidence(String provider) {
		Scholarship parsed = parse(provider, "건국대학교 재학생", "건국대학교 재학생");

		assertThat(parsed.getProvider()).isEqualTo(provider);
		assertThat(parsed.getTargetSchoolScope()).isEqualTo(TargetSchoolScope.SPECIFIC);
		assertThat(parsed.getTargetSchools()).containsExactly(EligibilityFixtures.KONKUK);
		assertThat(parsed.getTargetSchoolEvidence()).isEqualTo("건국대학교 재학생");
	}

	@Test
	@DisplayName("운영기관이 건국대여도 원문에 대상 학교 근거가 없으면 미확인으로 둔다")
	void providerAloneIsNotEvidence() {
		Scholarship parsed = parse("건국대학교", "성적 우수 학생", "건국대학교 재학생");

		assertThat(parsed.getTargetSchoolScope()).isEqualTo(TargetSchoolScope.UNKNOWN);
		assertThat(parsed.getTargetSchools()).isEmpty();
		assertThat(parsed.getEligibilityDataStatus()).isEqualTo(EligibilityCriteria.DataStatus.REVIEW_REQUIRED);
	}

	@Test
	@DisplayName("school_id 는 공고를 낸 학교로 유지되고, 대상 학교와 따로 저장된다")
	void schoolIdStillFollowsProvider() {
		assertThat(parse("건국대학교", "건국대학교 재학생", "건국대학교 재학생").getSchool())
				.isSameAs(EligibilityFixtures.KONKUK);
		assertThat(parse("건국대학교 장학복지팀", "건국대학교 재학생", "건국대학교 재학생").getSchool()).isNull();
	}

	/** 실제 파서와 학교 해석기로 공고 한 건을 처리한다. */
	private Scholarship parse(String provider, String eligibility, String quoted) {
		SchoolRepository schoolRepository = mock(SchoolRepository.class);
		when(schoolRepository.findFirstByName(any())).thenReturn(Optional.empty());
		when(schoolRepository.findAll())
				.thenReturn(List.of(EligibilityFixtures.KONKUK, EligibilityFixtures.KYUNGHEE));
		RawScholarshipRepository rawRepository = mock(RawScholarshipRepository.class);
		ScholarshipRepository scholarshipRepository = mock(ScholarshipRepository.class);
		LlmClient llmClient = mock(LlmClient.class);
		ObjectMapper objectMapper = new ObjectMapper();
		UnivNoticeLlmParsingService service = new UnivNoticeLlmParsingService(
				rawRepository, mock(ImageStorageService.class), scholarshipRepository,
				mock(ScholarshipConditionRepository.class), mock(ScholarshipDocumentRepository.class),
				new UnivNoticeLlmParser(objectMapper), new SchoolResolver(schoolRepository), llmClient,
				mock(NoticeParseLogRepository.class),
				new LlmProperties("test-model", "test-model", "test-model", "test-model", 4096), objectMapper,
				new ConditionRefResolver(mock(RegionResolver.class), mock(FamilyTypeRepository.class),
						mock(InterestRepository.class)),
				mock(CrawledScholarshipTimelineService.class), new TemporalCandidateParser());

		RawScholarship raw = RawScholarship.builder()
				.source("UNIV_TEST")
				.sourceId("1")
				.sourceUrl("https://example.com/notice/1")
				.rawHtml("<html><body><div class='artclView'>장학생을 모집합니다. 지원자격 : " + eligibility + ". "
						+ "제출서류 : 신청서. 자세한 내용은 담당 부서의 안내를 확인하고 기한 안에 신청하시기 바랍니다."
						+ "</div></body></html>")
				.parseStatus(ParseStatus.PENDING)
				.build();
		ReflectionTestUtils.setField(raw, "id", 1L);
		when(rawRepository.findBySourceStartingWithAndParseStatusAndDismissedAtIsNullOrderByIdAsc(
				eq("UNIV_"), eq(ParseStatus.PENDING), any(Pageable.class))).thenReturn(List.of(raw));
		when(llmClient.chat(any())).thenReturn("""
				{"title":"장학생 모집","provider":"%s","documents":["신청서"],
				 "conditions":[{"type":"UNIVERSITY_TYPE","evidence":"%s",
				   "necessity":"REQUIRED","refLabels":[],"operator":null,"valueInt":null,"valueIntMax":null}],
				 "targetSchoolScope":"SPECIFIC","targetSchoolNames":["건국대학교"],
				 "targetSchoolEvidence":"%s","noRestrictionsEvidence":""}
				""".formatted(provider, quoted, quoted));
		when(scholarshipRepository.findByDedupKey(any())).thenReturn(Optional.empty());
		when(scholarshipRepository.save(any(Scholarship.class)))
				.thenAnswer(invocation -> invocation.getArgument(0));

		service.parse(20, false, false);

		assertThat(raw.getParseStatus()).isEqualTo(ParseStatus.PARSED);
		return raw.getScholarship();
	}
}
