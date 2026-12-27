package com.wishconnect.domain.scholarship.eligibility;

import com.wishconnect.domain.common.entity.Major;
import com.wishconnect.domain.common.entity.MajorCategory;
import com.wishconnect.domain.common.entity.Region;
import com.wishconnect.domain.common.entity.School;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.Membership;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.MembershipOperator;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.Target;
import com.wishconnect.domain.scholarship.eligibility.EligibilityDecision.Result;
import com.wishconnect.domain.scholarship.eligibility.EligibilityDecision.UnknownReason;
import com.wishconnect.domain.scholarship.eligibility.TargetMasterLookup.RegionNode;
import com.wishconnect.domain.scholarship.util.MatchProfile;
import com.wishconnect.domain.user.entity.EnrollmentStatus;
import com.wishconnect.domain.user.entity.UserProfile;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 학교·전공·지역 등 대상 목록을 프로필과 대조한다.
 *
 * <p>이름이 비슷하다는 이유로 일치로 보지 않는다. 일치는 마스터 ID나 코드가 같을 때뿐이다.
 */
@Component
@RequiredArgsConstructor
class MembershipJudge {

	/** 여러 대상의 사유가 다르면 공고 쪽 문제를 먼저 알린다. 프로필을 채워도 풀리지 않기 때문이다. */
	private static final List<UnknownReason> REASON_ORDER = List.of(
			UnknownReason.SOURCE_UNVERIFIED, UnknownReason.UNSUPPORTED_CONDITION, UnknownReason.MISSING_PROFILE);

	private final TargetMasterLookup masters;

	Outcome judge(Membership membership, MatchProfile profile) {
		if (membership.operator() == null) {
			return Outcome.unknown(UnknownReason.SOURCE_UNVERIFIED);
		}
		Outcome any = anyOf(membership.targets(), profile);
		if (membership.operator() == MembershipOperator.INCLUDED || any.result() == Result.UNKNOWN) {
			return any;
		}
		return Outcome.of(any.result() == Result.MISMATCH);
	}

	/** 하나라도 일치하면 MATCH, 모두 불일치가 확정되면 MISMATCH, 그 외에는 UNKNOWN이다. */
	Outcome anyOf(List<Target> targets, MatchProfile profile) {
		if (targets.isEmpty()) {
			return Outcome.unknown(UnknownReason.SOURCE_UNVERIFIED);
		}
		List<Outcome> outcomes = targets.stream().map(target -> compare(target, profile)).toList();
		if (outcomes.contains(Outcome.MATCH)) {
			return Outcome.MATCH;
		}
		return REASON_ORDER.stream()
				.map(Outcome::unknown)
				.filter(outcomes::contains)
				.findFirst()
				.orElse(Outcome.MISMATCH);
	}

	private Outcome compare(Target target, MatchProfile profile) {
		if (target.type() == null || target.key() == null || target.key().isBlank()) {
			return Outcome.unknown(UnknownReason.SOURCE_UNVERIFIED);
		}
		return switch (target.type()) {
			case MAJOR_CATEGORY -> code(target, MajorCategory.values(), profile.majorCategoryCode());
			case ENROLLMENT_STATUS -> code(target, EnrollmentStatus.values(), profile.enrollmentStatusCode());
			case SCHOOL, FACULTY, MAJOR, REGION, FAMILY_TYPE, FINANCIAL_AID_TYPE -> {
				Long id = idOf(target.key());
				yield id == null ? Outcome.unknown(UnknownReason.SOURCE_UNVERIFIED) : byId(target, id, profile);
			}
		};
	}

	private Outcome byId(Target target, Long id, MatchProfile matchProfile) {
		UserProfile profile = matchProfile.profile();
		return switch (target.type()) {
			case SCHOOL -> school(id, target.sourceLabel(), profile == null ? null : profile.getSchool());
			case MAJOR -> major(id, profile == null ? null : profile.getMajor());
			case REGION -> region(id, matchProfile);
			case FAMILY_TYPE -> familyType(id, matchProfile.familyTypeIds());
			case FINANCIAL_AID_TYPE -> matchProfile.interestIds().isEmpty()
					? Outcome.unknown(UnknownReason.MISSING_PROFILE)
					: Outcome.of(matchProfile.interestIds().contains(id));
			// 프로필에는 단과대학이 없다. 학과나 계열로 추정하지 않는다.
			case FACULTY -> Outcome.unknown(UnknownReason.MISSING_PROFILE);
			default -> throw new IllegalStateException("ID로 비교하지 않는 대상: " + target.type());
		};
	}

	/** 직접 입력한 학교는 같은 학교라도 새 행이 생긴다. 표기만 다른 이름이면 불일치로 확정하지 않는다. */
	private static Outcome school(Long id, String sourceLabel, School school) {
		if (school == null) {
			return Outcome.unknown(UnknownReason.MISSING_PROFILE);
		}
		if (id.equals(school.getId())) {
			return Outcome.MATCH;
		}
		if (sourceLabel == null || sourceLabel.isBlank()) {
			return Outcome.unknown(UnknownReason.SOURCE_UNVERIFIED);
		}
		if (school.getName() == null || school.getName().isBlank()) {
			return Outcome.unknown(UnknownReason.MISSING_PROFILE);
		}
		return schoolNameKey(sourceLabel).equals(schoolNameKey(school.getName()))
				? Outcome.unknown(UnknownReason.SOURCE_UNVERIFIED) : Outcome.MISMATCH;
	}

	/** 공백과 "대"·"대학교" 차이만 없앤다. 이름의 일부가 같은 학교는 구분된 채로 남는다. */
	private static String schoolNameKey(String name) {
		return name.replaceAll("\\s+", "").replaceAll("대학교$", "대");
	}

	/** 같은 전공도 학교마다 이름이 달라, 계열까지 다를 때만 불일치로 확정한다. */
	private Outcome major(Long id, Major major) {
		if (major == null) {
			return Outcome.unknown(UnknownReason.MISSING_PROFILE);
		}
		if (id.equals(major.getId())) {
			return Outcome.MATCH;
		}
		if (major.getCategory() == null) {
			return Outcome.unknown(UnknownReason.MISSING_PROFILE);
		}
		Optional<MajorCategory> target = masters.majorCategory(id);
		return target.isEmpty() || target.get() == major.getCategory()
				? Outcome.unknown(UnknownReason.SOURCE_UNVERIFIED) : Outcome.MISMATCH;
	}

	/** 시군구 거주자는 상위 시도 조건도 충족한다. 시도만 입력했으면 그 안의 시군구 조건은 알 수 없다. */
	private Outcome region(Long id, MatchProfile matchProfile) {
		if (matchProfile.regionIds().contains(id)) {
			return Outcome.MATCH;
		}
		Region region = matchProfile.profile() == null ? null : matchProfile.profile().getRegion();
		if (region == null || region.getId() == null) {
			return Outcome.unknown(UnknownReason.MISSING_PROFILE);
		}
		Optional<RegionNode> target = masters.region(id);
		if (target.isEmpty()) {
			return Outcome.unknown(UnknownReason.SOURCE_UNVERIFIED);
		}
		return region.getId().equals(target.get().parentId())
				? Outcome.unknown(UnknownReason.MISSING_PROFILE) : Outcome.MISMATCH;
	}

	/** 온보딩에서 고르지 않은 항목이 "해당 없음"인지 "건너뜀"인지 구별할 수 없어 불일치를 확정하지 않는다. */
	private static Outcome familyType(Long id, Set<Long> selected) {
		return selected.contains(id) ? Outcome.MATCH : Outcome.unknown(UnknownReason.MISSING_PROFILE);
	}

	private static Outcome code(Target target, Enum<?>[] known, String actual) {
		if (Arrays.stream(known).noneMatch(value -> value.name().equals(target.key()))) {
			return Outcome.unknown(UnknownReason.SOURCE_UNVERIFIED);
		}
		return actual == null
				? Outcome.unknown(UnknownReason.MISSING_PROFILE) : Outcome.of(target.key().equals(actual));
	}

	private static Long idOf(String key) {
		try {
			return Long.valueOf(key);
		} catch (NumberFormatException e) {
			return null;
		}
	}
}
