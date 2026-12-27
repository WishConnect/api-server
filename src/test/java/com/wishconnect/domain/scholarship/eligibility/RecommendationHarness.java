package com.wishconnect.domain.scholarship.eligibility;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.wishconnect.domain.application.repository.EssayRepository;
import com.wishconnect.domain.common.repository.ImageRepository;
import com.wishconnect.domain.common.service.ImageStorageService;
import com.wishconnect.domain.insight.repository.InsightRepository;
import com.wishconnect.domain.scholarship.dto.CalendarScope;
import com.wishconnect.domain.scholarship.dto.CuratedScholarshipResponse;
import com.wishconnect.domain.scholarship.dto.CuratedSort;
import com.wishconnect.domain.scholarship.dto.HomeSummaryResponse;
import com.wishconnect.domain.scholarship.dto.ScholarshipCalendarResponse;
import com.wishconnect.domain.scholarship.dto.ScholarshipDetailResponse;
import com.wishconnect.domain.scholarship.eligibility.EligibilityFixtures.Notice;
import com.wishconnect.domain.scholarship.entity.Scholarship;
import com.wishconnect.domain.scholarship.repository.ScholarshipConditionRepository;
import com.wishconnect.domain.scholarship.repository.ScholarshipDocumentRepository;
import com.wishconnect.domain.scholarship.repository.ScholarshipRepository;
import com.wishconnect.domain.scholarship.repository.ScholarshipTimelineRepository;
import com.wishconnect.domain.scholarship.repository.ScrapRepository;
import com.wishconnect.domain.scholarship.service.ScholarshipCalendarService;
import com.wishconnect.domain.scholarship.service.ScholarshipDetailService;
import com.wishconnect.domain.scholarship.service.ScholarshipEligibilityGate;
import com.wishconnect.domain.scholarship.service.ScholarshipRecommendationService;
import com.wishconnect.domain.user.entity.Interest;
import com.wishconnect.domain.user.entity.UserInterest;
import com.wishconnect.domain.user.entity.UserProfile;
import com.wishconnect.domain.user.repository.UserFamilyTypeRepository;
import com.wishconnect.domain.user.repository.UserInterestRepository;
import com.wishconnect.domain.user.repository.UserProfileRepository;
import com.wishconnect.domain.user.repository.UserRepository;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** 저장소만 대신하고 나머지는 실제 코드를 연결한 추천 흐름. */
final class RecommendationHarness {

	private static final UUID USER_ID = UUID.fromString("00000000-0000-0000-0000-000000000001");

	private final ScholarshipRepository scholarshipRepository = mock(ScholarshipRepository.class);
	private final ScholarshipConditionRepository conditionRepository = mock(ScholarshipConditionRepository.class);
	private final UserProfileRepository profileRepository = mock(UserProfileRepository.class);
	private final UserInterestRepository interestRepository = mock(UserInterestRepository.class);
	private final ScrapRepository scrapRepository = mock(ScrapRepository.class);
	private final ImageRepository imageRepository = mock(ImageRepository.class);
	private final Map<Long, EligibilityCriteria> verified = new HashMap<>();
	private final LegacyEligibilityCriteriaAssembler legacyAssembler = new LegacyEligibilityCriteriaAssembler();
	private final ScholarshipEligibilityService eligibilityService = new ScholarshipEligibilityService(
			conditionRepository, profileRepository, mock(UserFamilyTypeRepository.class), interestRepository,
			(scholarship, rows) -> verified.containsKey(scholarship.getId())
					? verified.get(scholarship.getId()) : legacyAssembler.assemble(scholarship, rows),
			TestConditionJudge.create(), new DefaultEligibilityEvaluator());
	private final ScholarshipRecommendationService recommendationService = new ScholarshipRecommendationService(
			scholarshipRepository, mock(EssayRepository.class), mock(InsightRepository.class),
			eligibilityService, mock(UserRepository.class), scrapRepository, imageRepository,
			mock(ImageStorageService.class), new ScholarshipEligibilityGate());
	private final ScholarshipCalendarService calendarService = new ScholarshipCalendarService(
			scholarshipRepository, scrapRepository, recommendationService);

	private final ScholarshipDetailService detailService = new ScholarshipDetailService(
			scholarshipRepository, conditionRepository, mock(ScholarshipDocumentRepository.class),
			mock(ScholarshipTimelineRepository.class), scrapRepository, eligibilityService, recommendationService,
			imageRepository, mock(ImageStorageService.class));

	private RecommendationHarness(UserProfile profile, List<Notice> notices) {
		List<Scholarship> scholarships = notices.stream().map(Notice::scholarship).toList();
		when(profileRepository.findByUserId(USER_ID)).thenReturn(Optional.ofNullable(profile));
		when(scholarshipRepository.findAllOpenForRecommendation(anyCollection(), any())).thenReturn(scholarships);
		when(scholarshipRepository.findScheduledBetween(any(), any())).thenReturn(scholarships);
		when(conditionRepository.findAllByScholarshipIn(scholarships))
				.thenReturn(EligibilityFixtures.allConditions(notices));
		notices.forEach(notice -> {
			// 수집으로 만든 공고는 검수 대기로 시작한다. 공개된 공고를 전제로 한다.
			notice.scholarship().releaseReviewHold();
			when(scholarshipRepository.findById(notice.id())).thenReturn(Optional.of(notice.scholarship()));
			when(conditionRepository.findAllByScholarshipId(notice.id())).thenReturn(notice.conditions());
		});
	}

	static RecommendationHarness onboarded(UserProfile profile, Notice... notices) {
		profile.completeOnboarding();
		return new RecommendationHarness(profile, List.of(notices));
	}

	/** @param profile 온보딩을 끝내지 않은 프로필. 프로필이 아예 없으면 null */
	static RecommendationHarness notOnboarded(UserProfile profile, Notice... notices) {
		return new RecommendationHarness(profile, List.of(notices));
	}

	/** 원문 검수가 끝난 공고로 바꾼다. 지정하지 않은 공고는 저장 행에서 만든 UNVERIFIED 다. */
	RecommendationHarness verified(Notice notice, EligibilityCriteria criteria) {
		verified.put(notice.id(), criteria);
		return this;
	}

	RecommendationHarness withInterest(long interestId) {
		UserInterest interest = UserInterest.builder()
				.interest(Interest.builder().id(interestId).name("등록금 지원").build()).build();
		when(interestRepository.findAllByUserProfile_User_Id(USER_ID)).thenReturn(List.of(interest));
		return this;
	}

	CuratedScholarshipResponse curate() {
		return recommendationService.getCuratedScholarships(USER_ID, CuratedSort.DEADLINE, 1, 10);
	}

	CuratedScholarshipResponse curate(int page, int size) {
		return recommendationService.getCuratedScholarships(USER_ID, CuratedSort.DEADLINE, page, size);
	}

	HomeSummaryResponse home() {
		return recommendationService.getHomeSummary(USER_ID);
	}

	/** 공고 마감일이 있는 달의 맞춤 달력. */
	ScholarshipCalendarResponse matchedCalendar(Notice notice) {
		LocalDateTime endAt = notice.scholarship().getApplicationEndAt();
		return calendarService.getCalendar(USER_ID, endAt.getYear(), endAt.getMonthValue(), CalendarScope.MATCHED);
	}

	ScholarshipDetailResponse detail(Notice notice) {
		return detailService.getDetail(USER_ID, notice.id());
	}

	ScholarshipDetailResponse guestDetail(Notice notice) {
		return detailService.getDetail(null, notice.id());
	}

	List<Long> notificationTargets(int limit) {
		return recommendationService.findTopEligibleIds(USER_ID, limit);
	}

	/** 여러 공고를 판정해도 조건 조회는 한 번이어야 한다. */
	void verifyConditionsLoadedOnce() {
		verify(conditionRepository, times(1)).findAllByScholarshipIn(any());
		verifyNoMoreInteractions(conditionRepository);
	}
}
