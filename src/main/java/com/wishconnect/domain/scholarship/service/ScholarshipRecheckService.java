package com.wishconnect.domain.scholarship.service;

import com.wishconnect.domain.application.entity.EssayStatus;
import com.wishconnect.domain.application.repository.EssayRepository;
import com.wishconnect.domain.scholarship.dto.ScholarshipRecheckHoldResponse;
import com.wishconnect.domain.scholarship.dto.ScholarshipRecheckHoldResponse.Skipped;
import com.wishconnect.domain.scholarship.dto.ScholarshipRecheckResponse;
import com.wishconnect.domain.scholarship.dto.ScholarshipRecheckResponse.Item;
import com.wishconnect.domain.scholarship.entity.Scholarship;
import com.wishconnect.domain.scholarship.entity.TargetSchoolScope;
import com.wishconnect.domain.scholarship.repository.ScholarshipRepository;
import com.wishconnect.domain.scholarship.repository.ScrapRepository;
import com.wishconnect.domain.scholarship.util.ScholarshipAnomalies;
import com.wishconnect.global.exception.CustomException;
import com.wishconnect.global.exception.ErrorCode;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 대상 학교·자격 검수 규칙이 생기기 전에 공개된 공고의 재점검.
 *
 * <p>기존 공고는 모두 미확인으로 시작하므로 규칙을 그대로 적용하면 한꺼번에 사라진다. 그래서 자동으로 숨기지 않고,
 * 관리자가 미리보기로 스크랩·자소서 영향을 본 뒤 고른 공고만 검수 대기로 돌린다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ScholarshipRecheckService {

	static final int MAX_PAGE_SIZE = 100;

	private final ScholarshipRepository scholarshipRepository;
	private final ScrapRepository scrapRepository;
	private final EssayRepository essayRepository;

	/**
	 * @param issue      {@link ScholarshipAnomalies#TARGET_SCHOOL_UNKNOWN} 또는
	 *                   {@link ScholarshipAnomalies#ELIGIBILITY_REVIEW_REQUIRED}
	 * @param activeOnly 추천에 나올 수 있는 공고만. 마감된 공고까지 보려면 false
	 */
	@Transactional(readOnly = true)
	public ScholarshipRecheckResponse list(String issue, boolean activeOnly, int page, int size) {
		if (!ScholarshipAnomalies.TARGET_SCHOOL_UNKNOWN.equals(issue)
				&& !ScholarshipAnomalies.ELIGIBILITY_REVIEW_REQUIRED.equals(issue)) {
			throw new CustomException(ErrorCode.INVALID_INPUT);
		}
		Page<Scholarship> found = scholarshipRepository.findAll(open(activeOnly).and(having(issue)),
				PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), MAX_PAGE_SIZE),
						Sort.by(Sort.Direction.DESC, "id")));
		Function<Scholarship, Item> toItem = itemMapper(found.getContent());
		return new ScholarshipRecheckResponse(
				scholarshipRepository.count(open(activeOnly).and(having(ScholarshipAnomalies.TARGET_SCHOOL_UNKNOWN))),
				scholarshipRepository.count(
						open(activeOnly).and(having(ScholarshipAnomalies.ELIGIBILITY_REVIEW_REQUIRED))),
				found.map(toItem));
	}

	/** 고른 공고를 검수 대기로 돌린다. dryRun 이면 무엇이 바뀔지만 계산한다. */
	@Transactional
	public ScholarshipRecheckHoldResponse hold(List<Long> scholarshipIds, boolean dryRun) {
		LinkedHashSet<Long> ids = new LinkedHashSet<>(scholarshipIds);
		Map<Long, Scholarship> found = scholarshipRepository.findAllById(ids).stream()
				.collect(Collectors.toMap(Scholarship::getId, Function.identity()));
		List<Scholarship> targets = new ArrayList<>();
		List<Skipped> skipped = new ArrayList<>();
		for (Long id : ids) {
			Scholarship scholarship = found.get(id);
			if (scholarship == null || scholarship.isDeleted()) {
				skipped.add(new Skipped(id, "NOT_FOUND"));
			} else if (scholarship.isReviewHeld()) {
				skipped.add(new Skipped(id, "ALREADY_HELD"));
			} else if (ScholarshipAnomalies.eligibilityIssues(scholarship).isEmpty()) {
				// 미리보기 뒤에 다른 관리자가 검수를 마쳤으면 숨기지 않는다.
				skipped.add(new Skipped(id, "NO_ISSUE"));
			} else {
				targets.add(scholarship);
			}
		}
		List<Item> items = targets.stream().map(itemMapper(targets)).toList();
		if (!dryRun) {
			targets.forEach(Scholarship::holdForReview);
			log.info("[Recheck] 공개 공고 검수 대기 전환 {}건, 건너뜀 {}건", targets.size(), skipped.size());
		}
		return new ScholarshipRecheckHoldResponse(dryRun, items, skipped,
				items.stream().mapToLong(Item::scrapCount).sum(),
				items.stream().mapToLong(Item::openEssayCount).sum());
	}

	private static Specification<Scholarship> open(boolean activeOnly) {
		return (root, query, cb) -> {
			var visible = cb.and(cb.isNull(root.get("deletedAt")), cb.isNull(root.get("reviewHeldAt")));
			return activeOnly ? cb.and(visible, cb.isTrue(root.get("active"))) : visible;
		};
	}

	/** {@link ScholarshipAnomalies#eligibilityIssues} 와 같은 규칙. */
	private static Specification<Scholarship> having(String issue) {
		return (root, query, cb) -> ScholarshipAnomalies.TARGET_SCHOOL_UNKNOWN.equals(issue)
				? cb.equal(root.get("targetSchoolScope"), TargetSchoolScope.UNKNOWN)
				: cb.not(root.get("eligibilityDataStatus").in(ScholarshipAnomalies.REVIEWED_STATUSES));
	}

	private Function<Scholarship, Item> itemMapper(Collection<Scholarship> scholarships) {
		List<Long> ids = scholarships.stream().map(Scholarship::getId).toList();
		Map<Long, Long> scraps = ids.isEmpty() ? Map.of() : counts(scrapRepository.countGroupByScholarship(ids));
		Map<Long, Long> essays = ids.isEmpty() ? Map.of()
				: counts(essayRepository.countGroupByScholarshipExcludingStatus(ids, EssayStatus.COMPLETED));
		return value -> new Item(value.getId(), value.getTitle(), value.getProvider(), value.getRecruitmentStatus(),
				value.getApplicationEndAt(), ScholarshipAnomalies.eligibilityIssues(value),
				value.getTargetSchoolScope(), value.getEligibilityDataStatus(),
				scraps.getOrDefault(value.getId(), 0L), essays.getOrDefault(value.getId(), 0L));
	}

	private static Map<Long, Long> counts(List<Object[]> rows) {
		Map<Long, Long> result = new HashMap<>();
		rows.forEach(row -> result.put((Long) row[0], (Long) row[1]));
		return result;
	}
}
