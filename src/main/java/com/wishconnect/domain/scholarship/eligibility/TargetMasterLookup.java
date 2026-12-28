package com.wishconnect.domain.scholarship.eligibility;

import com.wishconnect.domain.common.entity.Major;
import com.wishconnect.domain.common.entity.MajorCategory;
import com.wishconnect.domain.common.repository.MajorRepository;
import com.wishconnect.domain.common.repository.RegionRepository;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 조건 대상은 마스터 ID만 담고 있어, 불일치를 확정할 때 필요한 전공 계열과 상위 지역을 찾아 준다.
 *
 * <p>공고 수백 건을 한 번에 판정하므로 찾은 값은 기억해 둔다. 한 번 정해진 전공 계열과 상위 지역은
 * 바뀌지 않는다. 비어 있는 계열은 나중에 채워질 수 있어 기억하지 않는다.
 */
@Component
@RequiredArgsConstructor
class TargetMasterLookup {

	private final MajorRepository majorRepository;
	private final RegionRepository regionRepository;

	private final Map<Long, MajorCategory> majorCategories = new ConcurrentHashMap<>();
	private final Map<Long, RegionNode> regions = new ConcurrentHashMap<>();

	/** @param parentId 시도(최상위)면 null */
	record RegionNode(Long parentId) { }

	/** 전공이 없거나 계열을 모르면 비어 있다. */
	Optional<MajorCategory> majorCategory(Long majorId) {
		MajorCategory cached = majorCategories.get(majorId);
		if (cached != null) {
			return Optional.of(cached);
		}
		Optional<MajorCategory> found = majorRepository.findById(majorId).map(Major::getCategory);
		found.ifPresent(category -> majorCategories.put(majorId, category));
		return found;
	}

	/** 마스터에 없는 지역이면 비어 있다. */
	Optional<RegionNode> region(Long regionId) {
		RegionNode cached = regions.get(regionId);
		if (cached != null) {
			return Optional.of(cached);
		}
		Optional<RegionNode> found = regionRepository.findById(regionId)
				.map(region -> new RegionNode(region.getParent() == null ? null : region.getParent().getId()));
		found.ifPresent(region -> regions.put(regionId, region));
		return found;
	}
}
