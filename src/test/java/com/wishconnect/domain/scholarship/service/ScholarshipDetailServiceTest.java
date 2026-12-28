package com.wishconnect.domain.scholarship.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.wishconnect.domain.scholarship.dto.ScholarshipDetailResponse;
import com.wishconnect.domain.scholarship.eligibility.DefaultEligibilityEvaluator;
import com.wishconnect.domain.scholarship.eligibility.EligibilityDecision.Status;
import com.wishconnect.domain.scholarship.eligibility.LegacyEligibilityCriteriaAssembler;
import com.wishconnect.domain.scholarship.eligibility.ScholarshipEligibilityService;
import com.wishconnect.domain.scholarship.eligibility.TestConditionJudge;
import com.wishconnect.domain.scholarship.entity.ConditionOperator;
import com.wishconnect.domain.scholarship.entity.ConditionType;
import com.wishconnect.domain.scholarship.entity.RecruitmentStatus;
import com.wishconnect.domain.scholarship.entity.Scholarship;
import com.wishconnect.domain.scholarship.entity.ScholarshipCondition;
import com.wishconnect.domain.scholarship.entity.ScholarshipDocument;
import com.wishconnect.domain.scholarship.entity.ScholarshipType;
import com.wishconnect.domain.scholarship.repository.ScholarshipConditionRepository;
import com.wishconnect.domain.scholarship.repository.ScholarshipDocumentRepository;
import com.wishconnect.domain.scholarship.repository.ScholarshipRepository;
import com.wishconnect.domain.scholarship.repository.ScholarshipTimelineRepository;
import com.wishconnect.domain.scholarship.repository.ScrapRepository;
import com.wishconnect.domain.user.entity.UserProfile;
import com.wishconnect.domain.user.repository.UserFamilyTypeRepository;
import com.wishconnect.domain.user.repository.UserInterestRepository;
import com.wishconnect.domain.user.repository.UserProfileRepository;
import com.wishconnect.global.exception.CustomException;
import com.wishconnect.global.exception.ErrorCode;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
class ScholarshipDetailServiceTest {

	private static final UUID USER_ID = UUID.randomUUID();

	@Mock
	private ScholarshipRepository scholarshipRepository;

	@Mock
	private ScholarshipConditionRepository scholarshipConditionRepository;

	@Mock
	private ScholarshipDocumentRepository scholarshipDocumentRepository;

	@Mock
	private ScholarshipTimelineRepository scholarshipTimelineRepository;

	@Mock
	private ScrapRepository scrapRepository;

	@Mock
	private ScholarshipRecommendationService scholarshipRecommendationService;

	@Mock
	private com.wishconnect.domain.common.repository.ImageRepository imageRepository;

	@Mock
	private com.wishconnect.domain.common.service.ImageStorageService imageStorageService;

	@Mock
	private UserProfileRepository userProfileRepository;

	private ScholarshipDetailService scholarshipDetailService;

	@BeforeEach
	void setUp() {
		ScholarshipEligibilityService eligibilityService = new ScholarshipEligibilityService(
				scholarshipConditionRepository, userProfileRepository, mock(UserFamilyTypeRepository.class),
				mock(UserInterestRepository.class), new LegacyEligibilityCriteriaAssembler(),
				TestConditionJudge.create(), new DefaultEligibilityEvaluator());
		scholarshipDetailService = new ScholarshipDetailService(scholarshipRepository,
				scholarshipConditionRepository, scholarshipDocumentRepository, scholarshipTimelineRepository,
				scrapRepository, eligibilityService, scholarshipRecommendationService, imageRepository,
				imageStorageService);
	}

	private Scholarship scholarship(long id) {
		Scholarship scholarship = Scholarship.builder()
				.title("테스트 장학금")
				.provider("테스트재단")
				.scholarshipType(ScholarshipType.EXTERNAL)
				.amount(5_000_000L)
				.selectionCount(10)
				.applicationStartAt(LocalDateTime.now().minusDays(5))
				.applicationEndAt(LocalDateTime.now().plusDays(5))
				.recruitmentStatus(RecruitmentStatus.OPEN)
				.homepageUrl("https://example.com")
				.build();
		ReflectionTestUtils.setField(scholarship, "id", id);
		// 수집으로 만든 장학금은 검수 대기로 시작한다. 공개된 공고를 전제로 한다.
		scholarship.releaseReviewHold();
		return scholarship;
	}

	@Test
	@DisplayName("상세: 검수 대기 중인 새 장학금은 없는 장학금으로 본다")
	void heldScholarshipIsNotFound() {
		Scholarship held = scholarship(77L);
		ReflectionTestUtils.setField(held, "reviewHeldAt", LocalDateTime.now());
		org.mockito.BDDMockito.given(scholarshipRepository.findById(77L)).willReturn(java.util.Optional.of(held));

		org.assertj.core.api.Assertions.assertThatThrownBy(() -> scholarshipDetailService.getDetail(null, 77L))
				.isInstanceOf(com.wishconnect.global.exception.CustomException.class);
	}

	@Test
	@DisplayName("상세: 요약 테이블(조건 매핑)·모집기간 폴백 일정·서류·스크랩 여부를 반환한다")
	void returnsDetail() {
		Scholarship scholarship = scholarship(1L);
		given(scholarshipRepository.findById(1L)).willReturn(Optional.of(scholarship));
		given(scholarshipConditionRepository.findAllByScholarshipId(1L)).willReturn(List.of(
				ScholarshipCondition.builder()
						.scholarship(scholarship)
						.conditionType(ConditionType.ACADEMIC_CRITERIA)
						.operator(ConditionOperator.GTE)
						.valueString("평점 3.0 이상")
						.autoExtracted(false)
						.build()));
		given(scholarshipDocumentRepository.findAllByScholarshipIdOrderByDisplayOrderAsc(1L)).willReturn(List.of(
				ScholarshipDocument.builder()
						.scholarship(scholarship)
						.name("자기소개서 1부")
						.essay(true)
						.displayOrder(1)
						.build()));
		given(scholarshipTimelineRepository.findAllByScholarshipIdOrderByDisplayOrderAsc(1L)).willReturn(List.of());
		given(scrapRepository.existsByUserIdAndScholarshipId(USER_ID, 1L)).willReturn(true);
        given(imageRepository.findRepresentative(
				org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyLong()))
				.willReturn(Optional.empty());
		UserProfile profile = UserProfile.builder().build();
		profile.completeOnboarding();
		given(userProfileRepository.findByUserId(USER_ID)).willReturn(Optional.of(profile));
		given(scholarshipRecommendationService.getMatchReasons(any(), any(), any()))
				.willReturn(List.of("성적 기준 충족(평점 3.50)"));

		ScholarshipDetailResponse detail = scholarshipDetailService.getDetail(USER_ID, 1L);

		assertThat(detail.title()).isEqualTo("테스트 장학금");
		assertThat(detail.isScrapped()).isTrue();
		assertThat(detail.summary().gpaRequirement()).isEqualTo("평점 3.0 이상");
		assertThat(detail.summary().supportAmount()).isEqualTo("최대 500만원");
		assertThat(detail.summary().selectedCount()).isEqualTo("10명");
		assertThat(detail.selectionSchedule()).hasSize(1);
		assertThat(detail.selectionSchedule().get(0).step()).isEqualTo("서류접수");
		assertThat(detail.selectionSchedule().get(0).status()).isEqualTo("CURRENT");
		assertThat(detail.requiredDocuments()).extracting("name").containsExactly("자기소개서 1부");
		assertThat(detail.matchReasons()).isNotEmpty();
		assertThat(detail.eligibilityStatus()).isEqualTo(Status.NEEDS_VERIFICATION);
		assertThat(detail.conditionChecks()).extracting("requirement").containsExactly("평점 3.0 이상");
	}

	@Test
	@DisplayName("상세: 입력된 선발 일정은 모집기간 대체 줄 뒤에 붙고, 미정은 문구·UPCOMING 으로 나간다")
	void returnsTimelineAfterFallback() {
		Scholarship scholarship = scholarship(2L);
		given(scholarshipRepository.findById(2L)).willReturn(Optional.of(scholarship));
		given(scholarshipTimelineRepository.findAllByScholarshipIdOrderByDisplayOrderAsc(2L)).willReturn(List.of(
				com.wishconnect.domain.scholarship.entity.ScholarshipTimeline.builder()
						.stageCode(com.wishconnect.domain.scholarship.entity.TimelineStageCode.FINAL_RESULT)
						.title("최종 발표")
						.dateType(com.wishconnect.domain.scholarship.entity.TimelineDateType.TBD)
						.dateText("12월 중 예정")
						.origin(com.wishconnect.domain.scholarship.entity.TimelineOrigin.MANUAL)
						.build()));
        given(imageRepository.findRepresentative(
				org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyLong()))
				.willReturn(Optional.empty());

		ScholarshipDetailResponse detail = scholarshipDetailService.getDetail(null, 2L);

		assertThat(detail.selectionSchedule()).extracting(ScholarshipDetailResponse.ScheduleStep::step)
				.containsExactly("서류접수", "최종 발표");
		assertThat(detail.selectionSchedule().get(1).date()).isEqualTo("12월 중 예정");
		assertThat(detail.selectionSchedule().get(1).status()).isEqualTo("UPCOMING");
	}

	@Test
	@DisplayName("비로그인 상세는 스크랩·추천 사유 조회 없이 공개 정보를 반환한다")
	void guestReturnsPublicDetailWithoutPersonalDataLookup() {
		Scholarship scholarship = scholarship(1L);
		given(scholarshipRepository.findById(1L)).willReturn(Optional.of(scholarship));
		given(scholarshipConditionRepository.findAllByScholarshipId(1L)).willReturn(List.of());
		given(scholarshipDocumentRepository.findAllByScholarshipIdOrderByDisplayOrderAsc(1L))
				.willReturn(List.of());
		given(scholarshipTimelineRepository.findAllByScholarshipIdOrderByDisplayOrderAsc(1L))
				.willReturn(List.of());
        given(imageRepository.findRepresentative(
				org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyLong()))
				.willReturn(Optional.empty());

		ScholarshipDetailResponse detail = scholarshipDetailService.getDetail(null, 1L);

		assertThat(detail.isScrapped()).isFalse();
		assertThat(detail.matchReasons()).isEmpty();
		assertThat(detail.title()).isEqualTo("테스트 장학금");
		verify(scrapRepository, never()).existsByUserIdAndScholarshipId(any(), any());
		verify(scholarshipRecommendationService, never()).getMatchReasons(any(), any(), any());
		verify(userProfileRepository, never()).findByUserId(any());
		assertThat(detail.eligibilityStatus()).isNull();
	}

	@Test
	@DisplayName("없는 장학금이면 SCHOLARSHIP_NOT_FOUND")
	void notFound() {
		given(scholarshipRepository.findById(99L)).willReturn(Optional.empty());

		assertThatThrownBy(() -> scholarshipDetailService.getDetail(USER_ID, 99L))
				.isInstanceOf(CustomException.class)
				.extracting("errorCode")
				.isEqualTo(ErrorCode.SCHOLARSHIP_NOT_FOUND);
	}
}
