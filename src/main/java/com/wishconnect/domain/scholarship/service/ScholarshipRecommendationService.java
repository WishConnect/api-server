package com.wishconnect.domain.scholarship.service;

import com.wishconnect.domain.application.entity.EssayStatus;
import com.wishconnect.domain.application.repository.EssayRepository;
import com.wishconnect.domain.common.repository.ImageRepository;
import com.wishconnect.domain.common.service.ImageStorageService;
import com.wishconnect.domain.insight.repository.InsightRepository;
import com.wishconnect.domain.scholarship.dto.CuratedScholarshipResponse;
import com.wishconnect.domain.scholarship.dto.CuratedScholarshipResponse.Pagination;
import com.wishconnect.domain.scholarship.dto.CuratedScholarshipResponse.ScholarshipCard;
import com.wishconnect.domain.scholarship.dto.CuratedSort;
import com.wishconnect.domain.scholarship.dto.CuratedFilters;
import com.wishconnect.domain.scholarship.dto.DeadlineFilter;
import com.wishconnect.domain.scholarship.dto.CuratedViewMode;
import com.wishconnect.domain.scholarship.dto.HomeSummaryResponse;
import com.wishconnect.domain.scholarship.eligibility.ConditionDescriber;
import com.wishconnect.domain.scholarship.eligibility.EligibilityAssessment;
import com.wishconnect.domain.scholarship.eligibility.EligibilityAssessment.JudgedCondition;
import com.wishconnect.domain.scholarship.eligibility.EligibilityDecision.Result;
import com.wishconnect.domain.scholarship.eligibility.EligibilityDecision.Status;
import com.wishconnect.domain.scholarship.eligibility.ScholarshipEligibilityService;
import com.wishconnect.domain.scholarship.entity.RecruitmentStatus;
import com.wishconnect.domain.scholarship.entity.Scholarship;
import com.wishconnect.domain.scholarship.entity.ScholarshipType;
import com.wishconnect.domain.scholarship.repository.ScholarshipRepository;
import com.wishconnect.domain.scholarship.repository.ScrapRepository;
import com.wishconnect.domain.scholarship.util.MatchProfile;
import com.wishconnect.domain.scholarship.util.ScholarshipRanker;
import com.wishconnect.domain.user.entity.User;
import com.wishconnect.domain.user.entity.UserProfile;
import com.wishconnect.domain.user.repository.UserRepository;
import com.wishconnect.global.exception.CustomException;
import com.wishconnect.global.exception.ErrorCode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/*
큐레이팅 화면을 만든다. 화면은 로그인·온보딩 여부에 따라 셋으로 갈린다(CuratedViewMode).

- GUEST: 추천 없음. 지금 지원 가능한 공고를 정렬 드롭다운(최신 등록순/마감 임박순)대로만 준다.
- ONBOARDING_REQUIRED: 마감 임박 배너까지만. 교내·조건미충족 섹션은 화면에서 잠기므로 비운다.
- PERSONALIZED: 아래 프로필 룰 기반 추천(Phase 1).

PERSONALIZED 의 규칙:
- 자격은 ScholarshipEligibilityService 가 판정한다. 여기서는 상태에 따라 섹션을 나누고 순서만 매긴다.
- featured·campus·other·건수에는 ELIGIBLE 만 넣는다. NEEDS_VERIFICATION 은 따로 내려준다.
- featured = 지원 가능 공고 전체(점수순, 동점은 마감순, 같은 기관은 흩는다). campus = 소속 학교 키워드를 포함한 교내(INTERNAL).
 */
@Service
@RequiredArgsConstructor
public class ScholarshipRecommendationService {

	/**
	 * 목록에 보이는 상태.
	 *
	 * <p>{@code ALWAYS_OPEN} 은 마감일이 없어 자동 판정을 포기한 공고다("충원 시 마감").
	 * 열려 있는 건 사실이므로 숨기지 않는다 — 상태를 나눈 이유는 관리자가 확인하기 위해서지
	 * 사용자에게서 감추기 위해서가 아니다.
	 */
	private static final java.util.Set<RecruitmentStatus> VISIBLE_STATUSES =
			java.util.EnumSet.of(RecruitmentStatus.OPEN, RecruitmentStatus.ALWAYS_OPEN);

	private static final int DEADLINE_SOON_DAYS = 7;
	/** featured 전체 중 other 에서 제외할 첫 노출 개수. 프론트의 초기 카드 개수와 맞춘다. */
	private static final int FEATURED_LIMIT = 5;
	private static final String SECTION_FEATURED = "featured";
	private static final String SECTION_CAMPUS = "campus";
	private static final String SECTION_OTHER = "other";
	private static final String SECTION_INELIGIBLE = "ineligible";
	private static final String SECTION_NEEDS_VERIFICATION = "needsVerification";
	private static final int NEW_MATCHED_DAYS = 7;

	private final ScholarshipRepository scholarshipRepository;
	// 홈 요약의 "작성 중인 지원서" 칸. 도메인은 다르지만 집계 한 줄이라 별도 서비스를 두지 않는다.
	private final EssayRepository essayRepository;
	// 같은 이유로 "새로운 인사이트" 칸도 여기서 센다.
	private final InsightRepository insightRepository;
	private final ScholarshipEligibilityService eligibilityService;
	private final UserRepository userRepository;
	private final ScrapRepository scrapRepository;
	// 카드 그리드가 포스터 중심이라 목록에서도 이미지를 함께 내려준다.
	private final ImageRepository imageRepository;
	private final ImageStorageService imageStorageService;
	// 조건 미충족 목록에서 다른 학교·다른 지역 전용 공고를 걷어낸다.
	private final ScholarshipEligibilityGate eligibilityGate;

	/**
	 * 큐레이팅 메인. 로그인·온보딩 여부에 따라 세 가지 화면 중 하나를 만든다.
	 *
	 * @param userId 비로그인이면 {@code null}
	 * @param sort   비로그인 화면의 정렬 드롭다운. 나머지 상태에서는 화면에 드롭다운이 없어 쓰이지 않는다.
	 */
	@Transactional(readOnly = true)
	public CuratedScholarshipResponse getCuratedScholarships(
			UUID userId, CuratedSort sort, int page, int size) {
		return getCuratedScholarships(userId, sort, page, size, CuratedFilters.none());
	}

	@Transactional(readOnly = true)
	public CuratedScholarshipResponse getCuratedScholarships(
			UUID userId, CuratedSort sort, int page, int size, CuratedFilters filters) {
		if (filters.minAmount() != null && filters.maxAmount() != null
				&& filters.minAmount() > filters.maxAmount()) {
			throw new CustomException(ErrorCode.INVALID_INPUT);
		}

		if (userId == null) {
			return guestCurated(sort, page, size);
		}
		return eligibilityService.findPersonalProfile(userId)
				.map(profile -> personalizedCurated(userId, profile, page, size, filters))
				.orElseGet(() -> onboardingRequiredCurated(userId));
	}

	/**
	 * 비로그인 화면. 추천 로직을 태우지 않는다.
	 *
	 * <p>프로필이 없으면 모든 조건이 "판정 불가" 라 점수가 전부 0 으로 같아진다. 즉 채점을 해도
	 * 정렬에 아무 영향이 없으면서 조건 조회만 낭비된다. 그래서 조건을 아예 읽지 않고
	 * 정렬 기준만 적용한다.
	 */
	private CuratedScholarshipResponse guestCurated(CuratedSort sort, int page, int size) {
		List<Scholarship> open = scholarshipRepository.findAllOpenForRecommendation(
				VISIBLE_STATUSES, LocalDateTime.now());

		List<Scholarship> sorted = open.stream().sorted(comparatorFor(sort)).toList();
		Page<Scholarship> paged = slice(sorted, page, size);
		Map<Long, String> posters = findPosterUrls(
				paged.items().stream().map(Scholarship::getId).toList());

		// 비로그인은 스크랩 상태가 없고(로그인해야 스크랩할 수 있다) 판정 근거도 없다.
		List<ScholarshipCard> cards = paged.items().stream()
				.map(s -> ScholarshipCard.of(SECTION_OTHER, s, posters.get(s.getId()), 0, List.of(), null, false))
				.toList();

		return new CuratedScholarshipResponse(CuratedViewMode.GUEST, ScholarshipRanker.RANKER_VERSION,
				List.of(), 0, 0, List.of(), List.of(), List.of(), cards, paged.pagination());
	}

	/**
	 * 로그인했지만 온보딩 미완료. 마감 임박 배너까지만 채우고 나머지 섹션은 비운다.
	 *
	 * <p>교내·조건미충족 섹션은 화면에서 흐리게 잠기고 "프로필 업데이트하고 확인하기" 가 덮인다.
	 * 잠긴 자리에 실을 데이터를 굳이 내려보내지 않는다. 빈 배열이 "없음" 인지 "잠김" 인지는
	 * {@code viewMode} 로 구분한다.
	 */
	private CuratedScholarshipResponse onboardingRequiredCurated(UUID userId) {
		List<Scholarship> open = scholarshipRepository.findAllOpenForRecommendation(
				VISIBLE_STATUSES, LocalDateTime.now());

		// 근로장학은 추천 성격이 아니라 히어로 배너에 올리지 않는다(온보딩 완료 화면과 같은 기준).
		List<Scholarship> featured = open.stream()
				.filter(s -> s.getScholarshipType() != ScholarshipType.WORK_STUDY)
				.filter(s -> {
					Long dDay = CuratedScholarshipResponse.calculateDday(s.getApplicationEndAt());
					return dDay != null && dDay >= 0;
				})
				.sorted(comparatorFor(CuratedSort.DEADLINE))
				.limit(FEATURED_LIMIT)
				.toList();

		List<Long> featuredIds = featured.stream().map(Scholarship::getId).toList();
		Set<Long> scrappedIds = findScrappedIds(userId, featuredIds);
		Map<Long, String> posters = findPosterUrls(featuredIds);

		List<ScholarshipCard> cards = featured.stream()
				.map(s -> ScholarshipCard.of(SECTION_FEATURED, s, posters.get(s.getId()), 0, List.of(), null,
						scrappedIds.contains(s.getId())))
				.toList();

		return new CuratedScholarshipResponse(CuratedViewMode.ONBOARDING_REQUIRED, ScholarshipRanker.RANKER_VERSION,
				cards, 0, 0, List.of(), List.of(), List.of(), List.of(), new Pagination(1, 0, 0, 0));
	}

	private CuratedScholarshipResponse personalizedCurated(
			UUID userId, MatchProfile matchProfile, int page, int size, CuratedFilters filters) {
		UserProfile profile = matchProfile.profile();
		List<ScoredScholarship> scored = scoreOpenScholarships(matchProfile);

		// 화면에 노출되는 카드(featured/교내/그외)의 스크랩 여부를 한 번에 조회한다.
		// 상세·검색과 달리 큐레이팅 카드에 isScrapped 가 없어, 뒤로가기 시 스크랩 상태가 사라지던 문제 해결.
		Set<Long> scrappedIds = findScrappedIds(userId,
				scored.stream().map(s -> s.scholarship().getId()).toList());
		Map<Long, String> posters = findPosterUrls(
				scored.stream().map(s -> s.scholarship().getId()).toList());

		List<ScoredScholarship> eligibleList = scored.stream().filter(ScoredScholarship::eligible).toList();

		// 프론트가 처음 5건과 더보기를 나누므로, 지원 가능한 전체를 정렬해 내려준다.
		// 교내·교외·근로를 모두 포함하고 점수 동점일 때만 마감일을 본다. 같은 기관은 흩는다.
		List<ScoredScholarship> featured = rankEligible(eligibleList);
		Set<Long> featuredTopIds = featured.stream().limit(FEATURED_LIMIT)
				.map(s -> s.scholarship().getId())
				.collect(Collectors.toSet());

		// 교내는 소속 학교 것만 노출한다. 학교 정보가 없으면 판단할 수 없어 비운다.
		// 타입이 INTERNAL 이 아니어도(근로장학이 대표적) 학교가 지정돼 있으면 교내로 본다.
		List<ScholarshipCard> campus = eligibleList.stream()
				.filter(s -> s.scholarship().getScholarshipType() == ScholarshipType.INTERNAL
						|| s.scholarship().getSchool() != null)
				.filter(s -> isSameSchool(s.scholarship(), profile))
				.sorted(recommendationComparator())
				.map(s -> s.toCard(SECTION_CAMPUS, scrappedIds, posters))
				.toList();

		// 그 외 추천: featured 첫 5건을 제외한 나머지 지원 가능 장학금.
		// 페이지를 자르기 전에 전체 순서를 정해야 페이지를 넘겨도 공고가 빠지거나 겹치지 않는다.
		List<ScoredScholarship> otherRanked = rankEligible(eligibleList.stream()
				.filter(s -> !featuredTopIds.contains(s.scholarship().getId()))
				.filter(s -> matchesFilters(s, filters, scrappedIds))
				.toList());
		List<ScholarshipCard> others = otherRanked.stream()
				.map(s -> s.toCard(SECTION_OTHER, scrappedIds, posters))
				.toList();

		// 조건 미충족은 모집 중인 전체 장학금을 대상으로 하며 근로도 제외하지 않는다.
		// 다만 사는 곳·다니는 학교가 다른 공고는 "조건이 아쉬운 공고"가 아니라 애초에 상관없는
		// 공고라, 여기에도 올리지 않는다.
		List<ScoredScholarship> ineligibleRanked = scored.stream()
				.filter(s -> s.status() == Status.INELIGIBLE)
				.filter(s -> eligibilityGate.belongsTo(s.assessment()))
				.filter(s -> matchesFilters(s, filters, scrappedIds))
				.sorted(recommendationComparator()).toList();
		List<ScholarshipCard> ineligible = ineligibleRanked.stream()
				.map(s -> s.toCard(SECTION_INELIGIBLE, scrappedIds, posters))
				.toList();

		List<ScholarshipCard> needsVerification = scored.stream()
				.filter(s -> s.status() == Status.NEEDS_VERIFICATION)
				.filter(s -> matchesFilters(s, filters, scrappedIds))
				.sorted(recommendationComparator())
				.map(s -> s.toCard(SECTION_NEEDS_VERIFICATION, scrappedIds, posters))
				.toList();

		Page<ScholarshipCard> paged = slice(others, page, size);

		return new CuratedScholarshipResponse(
				CuratedViewMode.PERSONALIZED,
				ScholarshipRanker.RANKER_VERSION,
				featured.stream().map(s -> s.toCard(SECTION_FEATURED, scrappedIds, posters)).toList(),
				eligibleList.size(),
				calculateProfileCompletionRate(profile),
				campus,
				ineligible,
				needsVerification,
				paged.items(),
				paged.pagination()
		);
	}

	/** 지원 가능한 공고를 점수순으로 세운 뒤 같은 기관이 몰리지 않게 흩는다. */
	private List<ScoredScholarship> rankEligible(List<ScoredScholarship> eligible) {
		return ScholarshipRanker.diversify(
				eligible.stream().sorted(recommendationComparator()).toList(),
				scored -> scored.scholarship().getProvider());
	}

	private Comparator<ScoredScholarship> recommendationComparator() {
		return Comparator.comparingInt(ScoredScholarship::matchScore).reversed()
				.thenComparing(ScoredScholarship::dDay,
						Comparator.nullsLast(Comparator.naturalOrder()))
				.thenComparing(s -> s.scholarship().getId());
	}

	private boolean matchesFilters(ScoredScholarship scored, CuratedFilters filters,
			Set<Long> scrappedIds) {
		Scholarship scholarship = scored.scholarship();
		if (filters.scholarshipType() != null
				&& scholarship.getScholarshipType() != filters.scholarshipType()) {
			return false;
		}
		if (filters.deadline() == DeadlineFilter.HAS_DEADLINE
				&& scholarship.getApplicationEndAt() == null) {
			return false;
		}
		if (filters.deadline() == DeadlineFilter.ALWAYS_OPEN
				&& scholarship.getRecruitmentStatus() != RecruitmentStatus.ALWAYS_OPEN) {
			return false;
		}
		if (filters.deadlineWithinDays() != null
				&& (scored.dDay() == null || scored.dDay() < 0
				|| scored.dDay() > filters.deadlineWithinDays())) {
			return false;
		}
		if (filters.minAmount() != null
				&& (scholarship.getAmount() == null || scholarship.getAmount() < filters.minAmount())) {
			return false;
		}
		if (filters.maxAmount() != null
				&& (scholarship.getAmount() == null || scholarship.getAmount() > filters.maxAmount())) {
			return false;
		}
		return !filters.scrappedOnly() || scrappedIds.contains(scholarship.getId());
	}

	/** 정렬 드롭다운을 비교자로 바꾼다. 마감일이 없는 공고는 어느 기준에서든 뒤로 민다. */
	private Comparator<Scholarship> comparatorFor(CuratedSort sort) {
		if (sort == CuratedSort.LATEST) {
			return Comparator.comparing(Scholarship::getCreatedAt,
							Comparator.nullsLast(Comparator.reverseOrder()))
					.thenComparing(Scholarship::getId, Comparator.reverseOrder());
		}
		return Comparator.comparing(Scholarship::getApplicationEndAt,
						Comparator.nullsLast(Comparator.naturalOrder()))
				.thenComparing(Scholarship::getId);
	}

	/**
	 * 목록을 페이지 하나로 자른다.
	 *
	 * <p>후보가 수백 건 규모라 DB 페이징 대신 메모리에서 자른다. 추천 점수는 DB 가 모르는 값이라
	 * 어차피 전량을 읽어 정렬해야 하고, 비로그인 목록만 따로 DB 페이징을 두면 같은 화면에
	 * 페이징 방식이 두 개가 된다. 후보가 크게 늘면 그때 함께 옮기는 편이 낫다.
	 */
	private <T> Page<T> slice(List<T> all, int page, int size) {
		int safePage = Math.max(page, 1);
		int safeSize = Math.max(size, 1);
		int fromIndex = Math.min((safePage - 1) * safeSize, all.size());
		int toIndex = Math.min(fromIndex + safeSize, all.size());
		int totalPages = (int) Math.ceil((double) all.size() / safeSize);
		return new Page<>(all.subList(fromIndex, toIndex),
				new Pagination(safePage, safeSize, all.size(), totalPages));
	}

	private record Page<T>(List<T> items, Pagination pagination) {
	}

    /** 카드에 실을 포스터 주소. 관리자 검수 이미지 우선, 같은 출처에서는 최신 행을 쓴다. */
	private Map<Long, String> findPosterUrls(List<Long> scholarshipIds) {
		if (scholarshipIds.isEmpty()) {
			return Map.of();
		}
		Map<Long, String> result = new HashMap<>();
		imageRepository.findAllByEntityTypeAndEntityIdIn(
						ImageStorageService.ENTITY_TYPE_SCHOLARSHIP, scholarshipIds)
				.forEach(image -> result.putIfAbsent(
						image.getEntityId(), imageStorageService.publicUrl(image.getS3Key())));
		return result;
	}

	/**
	 * 교내 장학금이 사용자 소속 학교의 것인지 판단한다.
	 *
	 * <p>Scholarship 엔티티에 학교 FK 가 없어 수집기가 넣은 {@code provider}(대학명)와
	 * 프로필의 학교명을 대조한다. 문자열 비교라 표기가 다르면 놓칠 수 있으므로,
	 * 추후 {@code school_id} FK 를 추가하는 것이 근본 해법이다.
	 */
	private boolean isSameSchool(Scholarship scholarship, UserProfile profile) {
		if (profile == null || profile.getSchool() == null) {
			return false;
		}
		// 학교가 지정돼 있으면 id 로 끝낸다. 문자열 대조는 표기가 다르면 빗나간다.
		if (scholarship.getSchool() != null && scholarship.getSchool().getId() != null) {
			return scholarship.getSchool().getId().equals(profile.getSchool().getId());
		}
		String schoolName = profile.getSchool().getName();
		String provider = scholarship.getProvider();
		if (schoolName == null || provider == null) {
			return false;
		}
		String normalizedProvider = normalizeSchoolName(provider);
		String normalizedSchool = normalizeSchoolName(schoolName);
		return normalizedProvider.contains(normalizedSchool) || normalizedSchool.contains(normalizedProvider);
	}

	/** 표기 차이(공백, "대학교"/"대") 를 흡수한다. */
	private String normalizeSchoolName(String name) {
		return name.replaceAll("\\s+", "").replaceAll("대학교$", "대");
	}

	/** 로그인 사용자가 스크랩한 장학금 ID 집합. 비로그인/후보 없음이면 빈 집합. */
	private Set<Long> findScrappedIds(UUID userId, List<Long> scholarshipIds) {
		if (userId == null || scholarshipIds.isEmpty()) {
			return Set.of();
		}
		return new HashSet<>(scrapRepository.findScrappedScholarshipIds(userId, scholarshipIds));
	}

	@Transactional(readOnly = true)
	public HomeSummaryResponse getHomeSummary(UUID userId) {
		// 큐레이팅 목록과 같은 판정으로 센다. 온보딩을 끝내지 않았으면 맞춤 건수는 0 이다.
		List<ScoredScholarship> eligibleList = eligibilityService.findPersonalProfile(userId)
				.map(this::scoreOpenScholarships).orElse(List.of()).stream()
				.filter(ScoredScholarship::eligible)
				.toList();

		LocalDateTime newSince = LocalDateTime.now().minusDays(NEW_MATCHED_DAYS);
		long newMatchedCount = eligibleList.stream()
				.filter(s -> s.scholarship().getCreatedAt() != null && s.scholarship().getCreatedAt().isAfter(newSince))
				.count();
		long urgentDeadlineCount = eligibleList.stream()
				.filter(s -> s.dDay() != null && s.dDay() >= 0 && s.dDay() <= DEADLINE_SOON_DAYS)
				.count();
		long writingApplicationCount =
				essayRepository.countByUser_IdAndStatus(userId, EssayStatus.NOT_STARTED)
						+ essayRepository.countByUser_IdAndStatus(userId, EssayStatus.IN_PROGRESS);
		long newInsightCount = insightRepository.countByCreatedAtAfter(newSince);

		// 인사말용 이름. 회원이 없으면 이름 없이라도 카드 4칸은 그려져야 하므로 예외로 막지 않는다.
		String userName = userRepository.findById(userId).map(User::getName).orElse(null);

		return new HomeSummaryResponse(userName, newMatchedCount, urgentDeadlineCount,
				writingApplicationCount, newInsightCount, newMatchedCount > 0);
	}

	/**
	 * 주어진 후보 중 사용자가 지원 가능한(ELIGIBLE) 장학금 id 집합. 온보딩을 끝내지 않았으면 비어 있다.
	 *
	 * <p>달력처럼 후보를 밖에서 정해 오는 화면에서 쓴다. {@link #scoreOpenScholarships} 는 OPEN 만
	 * 대상으로 잡아 아직 모집 시작 전(UPCOMING)인 공고가 빠지는데, 달력은 그걸 보여줘야 하므로
	 * 후보를 인자로 받는 형태가 따로 필요하다.
	 */
	@Transactional(readOnly = true)
	public Set<Long> filterEligibleIds(UUID userId, List<Scholarship> candidates) {
		if (candidates.isEmpty()) {
			return Set.of();
		}
		return eligibilityService.findPersonalProfile(userId)
				.map(profile -> eligibilityService.assessAll(candidates, profile).entrySet().stream()
						.filter(entry -> entry.getValue().status() == Status.ELIGIBLE)
						.map(Map.Entry::getKey)
						.collect(Collectors.toSet()))
				.orElse(Set.of());
	}

	/** 추천 알림 대상. 지원 가능한 공고 id 를 추천 순위대로 준다. 온보딩을 끝내지 않았으면 비어 있다. */
	@Transactional(readOnly = true)
	public List<Long> findTopEligibleIds(UUID userId, int limit) {
		List<ScoredScholarship> eligibleList = eligibilityService.findPersonalProfile(userId)
				.map(this::scoreOpenScholarships).orElse(List.of()).stream()
				.filter(ScoredScholarship::eligible)
				.toList();
		return rankEligible(eligibleList).stream()
				.limit(limit)
				.map(s -> s.scholarship().getId())
				.toList();
	}

	/** 상세 화면의 추천 이유. 판정은 호출한 쪽이 이미 받은 것을 그대로 쓴다. */
	public List<String> getMatchReasons(Scholarship scholarship, EligibilityAssessment assessment,
			MatchProfile matchProfile) {
		return score(scholarship, assessment, matchProfile).matchReasons();
	}

	private List<ScoredScholarship> scoreOpenScholarships(MatchProfile matchProfile) {
		List<Scholarship> openScholarships =
				scholarshipRepository.findAllOpenForRecommendation(VISIBLE_STATUSES, LocalDateTime.now());
		if (openScholarships.isEmpty()) {
			return List.of();
		}
		Map<Long, EligibilityAssessment> assessments = eligibilityService.assessAll(openScholarships, matchProfile);
		return openScholarships.stream()
				.map(scholarship -> score(scholarship, assessments.get(scholarship.getId()), matchProfile))
				.toList();
	}

	/** 이미 나온 자격 판정에 점수와 추천 이유를 붙인다. 자격 상태는 바꾸지 않는다. */
	private ScoredScholarship score(Scholarship scholarship, EligibilityAssessment assessment,
			MatchProfile matchProfile) {
		boolean eligible = assessment.status() == Status.ELIGIBLE;
		List<JudgedCondition> conditions = assessment.judgedConditions().stream()
				.filter(judged -> !eligible || appliesToMe(judged, assessment))
				.toList();
		Long dDay = CuratedScholarshipResponse.calculateDday(scholarship.getApplicationEndAt());
		ScholarshipRanker.Score scored = ScholarshipRanker.score(scholarship, assessment.criteria(),
				assessment.decision(), dDay);

		return new ScoredScholarship(scholarship, assessment, scored.total(), dDay,
				reasonsOf(assessment, conditions, scored, matchProfile));
	}

	/** 조건 대조에서 나온 사유를 먼저, 랭커의 설명을 뒤에 붙인다. */
	private static List<String> reasonsOf(EligibilityAssessment assessment, List<JudgedCondition> conditions,
			ScholarshipRanker.Score scored, MatchProfile matchProfile) {
		List<String> ranked = ScholarshipRanker.reasons(assessment.criteria(), assessment.decision(), scored);
		if (assessment.status() == Status.NEEDS_VERIFICATION) {
			return ranked;
		}
		List<String> matched = describe(conditions, Result.MATCH, matchProfile);
		if (assessment.status() == Status.INELIGIBLE && matched.isEmpty()) {
			return describe(conditions, Result.MISMATCH, matchProfile);
		}
		return Stream.concat(matched.stream(), ranked.stream()).distinct().toList();
	}

	/** 지원 가능한 공고에서는 공통 조건과 내가 충족한 전형만 본다. 다른 전형의 불일치는 나와 상관없다. */
	private static boolean appliesToMe(JudgedCondition judged, EligibilityAssessment assessment) {
		return judged.route() == null
				|| assessment.decision().matchedRouteIds().contains(judged.route().routeId());
	}

	private static List<String> describe(List<JudgedCondition> conditions, Result result, MatchProfile profile) {
		return conditions.stream()
				.filter(judged -> judged.judgement().result() == result)
				.map(judged -> ConditionDescriber.describe(judged, profile))
				.filter(java.util.Objects::nonNull)
				.distinct()
				.toList();
	}

	/** 매칭에 쓰이는 프로필 필드(9개) 중 채워진 비율(%). 프로필 없으면 0. */
	private int calculateProfileCompletionRate(UserProfile profile) {
		if (profile == null) {
			return 0;
		}
		Object[] fields = {
				profile.getSchool(), profile.getMajor(), profile.getRegion(), profile.getBirthDate(),
				profile.getGender(), profile.getEnrollmentStatus(), profile.getGrade(),
				profile.getCumulativeGpa() != null ? profile.getCumulativeGpa() : profile.getSemesterGpa(),
				profile.getIncomeLevel()
		};
		long filled = Stream.of(fields).filter(java.util.Objects::nonNull).count();
		return (int) Math.round(100.0 * filled / fields.length);
	}

	private record ScoredScholarship(Scholarship scholarship, EligibilityAssessment assessment, int matchScore,
			Long dDay, List<String> matchReasons) {

		Status status() {
			return assessment.status();
		}

		boolean eligible() {
			return status() == Status.ELIGIBLE;
		}

		ScholarshipCard toCard(String section, Set<Long> scrappedIds, Map<Long, String> posterUrls) {
			return ScholarshipCard.of(section, scholarship, posterUrls.get(scholarship.getId()), matchScore,
					matchReasons, status(), scrappedIds.contains(scholarship.getId()));
		}
	}
}
