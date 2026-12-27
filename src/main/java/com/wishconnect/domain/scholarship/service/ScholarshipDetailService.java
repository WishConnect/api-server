package com.wishconnect.domain.scholarship.service;

import com.wishconnect.domain.scholarship.dto.CuratedScholarshipResponse;
import com.wishconnect.domain.scholarship.dto.ScholarshipDetailResponse;
import com.wishconnect.domain.scholarship.dto.ScholarshipDetailResponse.ConditionCheck;
import com.wishconnect.domain.scholarship.dto.ScholarshipDetailResponse.RequiredDocument;
import com.wishconnect.domain.scholarship.dto.ScholarshipDetailResponse.ScheduleStep;
import com.wishconnect.domain.scholarship.dto.ScholarshipDetailResponse.Summary;
import com.wishconnect.domain.scholarship.eligibility.ConditionDescriber;
import com.wishconnect.domain.scholarship.eligibility.EligibilityAssessment;
import com.wishconnect.domain.scholarship.eligibility.ScholarshipEligibilityService;
import com.wishconnect.domain.scholarship.entity.ConditionType;
import com.wishconnect.domain.scholarship.entity.RecruitmentStatus;
import com.wishconnect.domain.scholarship.entity.Scholarship;
import com.wishconnect.domain.scholarship.entity.ScholarshipCondition;
import com.wishconnect.domain.scholarship.repository.ScholarshipConditionRepository;
import com.wishconnect.domain.scholarship.repository.ScholarshipDocumentRepository;
import com.wishconnect.domain.scholarship.repository.ScholarshipRepository;
import com.wishconnect.domain.scholarship.repository.ScholarshipTimelineRepository;
import com.wishconnect.domain.common.repository.ImageRepository;
import com.wishconnect.domain.common.service.ImageStorageService;
import com.wishconnect.domain.scholarship.repository.ScrapRepository;
import com.wishconnect.domain.scholarship.util.MatchProfile;
import com.wishconnect.global.exception.CustomException;
import com.wishconnect.global.exception.ErrorCode;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/*
장학금 상세 조회입니다. 요약 정보 테이블(조건 원문을 유형별로 매핑),
선발 일정 타임라인(접수 단계가 없으면 모집기간 "서류접수" 줄을 앞에 붙임, SelectionScheduleAssembler),
제출 서류 목록, 매칭 사유를 포함합니다.
 */
@Service
@RequiredArgsConstructor
public class ScholarshipDetailService {

	private final ScholarshipRepository scholarshipRepository;
	private final ScholarshipConditionRepository scholarshipConditionRepository;
	private final ScholarshipDocumentRepository scholarshipDocumentRepository;
	private final ScholarshipTimelineRepository scholarshipTimelineRepository;
	private final ScrapRepository scrapRepository;
	private final ScholarshipEligibilityService eligibilityService;
	private final ScholarshipRecommendationService scholarshipRecommendationService;
	private final ImageRepository imageRepository;
	private final ImageStorageService imageStorageService;

	@Transactional(readOnly = true)
	public ScholarshipDetailResponse getDetail(UUID userId, Long scholarshipId) {
		Scholarship scholarship = scholarshipRepository.findById(scholarshipId)
				// 검수 대기 중인 새 공고는 내린 공고처럼 없는 것으로 본다.
				.filter(Scholarship::isVisibleToUsers)
				.orElseThrow(() -> new CustomException(ErrorCode.SCHOLARSHIP_NOT_FOUND));

		List<ScholarshipCondition> conditions =
				scholarshipConditionRepository.findAllByScholarshipId(scholarshipId);
		List<RequiredDocument> documents =
				scholarshipDocumentRepository.findAllByScholarshipIdOrderByDisplayOrderAsc(scholarshipId).stream()
						.map(document -> new RequiredDocument(document.getName(), document.getDownloadUrl()))
						.toList();
		LocalDateTime now = LocalDateTime.now(SelectionScheduleAssembler.SERVICE_ZONE);
		var status = scholarship.getRecruitmentStatus();
		LocalDateTime start = scholarship.getApplicationStartAt();
		LocalDateTime end = scholarship.getApplicationEndAt();
		if (end != null && now.isAfter(end)) {
			status = RecruitmentStatus.CLOSED;
		} else if (start != null && status != RecruitmentStatus.CLOSED) {
			if (now.isBefore(start)) {
				status = RecruitmentStatus.UPCOMING;
			} else if (status == RecruitmentStatus.UPCOMING) {
				status = end == null ? RecruitmentStatus.ALWAYS_OPEN : RecruitmentStatus.OPEN;
			}
		}
		List<ScheduleStep> schedule = SelectionScheduleAssembler.assemble(
				scholarshipTimelineRepository.findAllByScholarshipIdOrderByDisplayOrderAsc(scholarshipId),
				start, end, now);

		// 비로그인·온보딩 미완료는 개인 판정을 하지 않는다. 상태는 null, 조건은 모두 판정 불가다.
		Optional<MatchProfile> profile = eligibilityService.findPersonalProfile(userId);
		EligibilityAssessment assessment = profile
				.map(mine -> eligibilityService.assess(scholarship, conditions, mine))
				.orElseGet(() -> eligibilityService.describe(scholarship, conditions));

		return new ScholarshipDetailResponse(
				scholarship.getId(),
				scholarship.getTitle(),
				scholarship.getProvider(),
				status == null ? null : status.name(),
				scholarship.getApplicationEndAt(),
				CuratedScholarshipResponse.calculateDday(scholarship.getApplicationEndAt()),
				userId != null && scrapRepository.existsByUserIdAndScholarshipId(userId, scholarshipId),
				List.of(),
                imageRepository.findRepresentative(
								ImageStorageService.ENTITY_TYPE_SCHOLARSHIP, scholarshipId)
						.map(image -> imageStorageService.publicUrl(image.getS3Key()))
						.orElse(null),
				// 검색으로 찾은 상세페이지가 있으면 그쪽을 준다. 기관 메인(homepageUrl)으로 보내면
				// 사용자가 장학금을 못 찾는다.
				org.springframework.util.StringUtils.hasText(scholarship.getDetailUrl())
						? scholarship.getDetailUrl() : scholarship.getHomepageUrl(),
				buildSummary(scholarship, conditions),
				schedule,
				documents,
				profile.map(mine -> scholarshipRecommendationService.getMatchReasons(scholarship, assessment, mine))
						.orElse(List.of()),
				assessment.status(),
				assessment.decision().matchedRouteIds(),
				buildConditionChecks(assessment, profile.orElse(null)),
				scholarship.isCombined(),
				new ScholarshipDetailResponse.Selection(
						scholarship.getEssayRequirement() == null
								? null : scholarship.getEssayRequirement().name(),
						scholarship.getEssayEvidence(),
						scholarship.getInterviewRequirement() == null
								? null : scholarship.getInterviewRequirement().name(),
						scholarship.getInterviewEvidence())
		);
	}

	/**
	 * 조건별 판정을 그대로 내려준다.
	 *
	 * <p>요약 테이블({@link Summary})은 조건 <b>원문</b>만 보여준다. 사용자가 정작 알고 싶은 건
	 * "그래서 내가 되는가" 인데, 지금은 충족 사유만 몇 줄 나가고 탈락 이유는 화면에 없다.
	 * 충족/불충족/판정 불가 세 값을 조건마다 붙여 보낸다 — 판정 불가를 불충족처럼 그리면
	 * 자격이 있는데도 포기하게 된다.
	 */
	private List<ConditionCheck> buildConditionChecks(EligibilityAssessment assessment, MatchProfile profile) {
		return assessment.judgedConditions().stream()
				.map(judged -> new ConditionCheck(
						judged.condition().type().name(),
						judged.condition().necessity() == null ? null : judged.condition().necessity().name(),
						judged.condition().evidence() == null ? null : judged.condition().evidence().quote(),
						judged.judgement().result().name(),
						ConditionDescriber.describe(judged, profile),
						judged.judgement().unknownReason(),
						judged.route() == null ? null : judged.route().routeId(),
						judged.route() == null ? null : judged.route().heading()))
				.toList();
	}

	/** 조건 원문을 유형별로 묶어 요약 테이블 필드에 매핑한다. 데이터가 없는 항목은 null. */
	private Summary buildSummary(Scholarship scholarship, List<ScholarshipCondition> conditions) {
		Map<ConditionType, String> byType = conditions.stream()
				.filter(condition -> condition.getValueString() != null && !condition.getValueString().isBlank())
				.collect(Collectors.groupingBy(ScholarshipCondition::getConditionType,
						Collectors.mapping(ScholarshipCondition::getValueString, Collectors.joining(" / "))));

		String targetAudience = joinNonNull(byType.get(ConditionType.UNIVERSITY_TYPE),
				byType.get(ConditionType.GRADE_LEVEL));
		return new Summary(
				targetAudience,
				CuratedScholarshipResponse.formatAmount(scholarship.getAmount()),
				scholarship.getSelectionCount() == null ? null : scholarship.getSelectionCount() + "명",
				byType.get(ConditionType.MAJOR_FIELD),
				byType.get(ConditionType.FINANCIAL_AID_TYPE),
				byType.get(ConditionType.RESTRICTION),
				scholarship.getProvider(),
				scholarship.getContact(),
				byType.get(ConditionType.SPECIFIC_QUALIFICATION),
				byType.get(ConditionType.ACADEMIC_CRITERIA),
				byType.get(ConditionType.INCOME_CRITERIA),
				byType.get(ConditionType.RECOMMENDATION_REQUIRED),
				formatPeriod(scholarship.getApplicationStartAt(), scholarship.getApplicationEndAt()),
				scholarship.getSubmissionMethod()
		);
	}

	private String formatPeriod(LocalDateTime start, LocalDateTime end) {
		return SelectionScheduleAssembler.formatPeriod(
				start == null ? null : start.toLocalDate(), end == null ? null : end.toLocalDate());
	}

	private String joinNonNull(String first, String second) {
		if (first == null) {
			return second;
		}
		return second == null ? first : first + " / " + second;
	}
}
