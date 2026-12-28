package com.wishconnect.domain.scholarship.eligibility;

import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.Condition;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.DataStatus;
import com.wishconnect.domain.scholarship.eligibility.EligibilityDecision.ConditionJudgement;
import com.wishconnect.domain.scholarship.eligibility.EligibilityDecision.Result;
import com.wishconnect.domain.scholarship.eligibility.EligibilityDecision.UnknownReason;
import com.wishconnect.domain.scholarship.entity.Scholarship;
import com.wishconnect.domain.scholarship.entity.ScholarshipCondition;
import com.wishconnect.domain.scholarship.repository.ScholarshipConditionRepository;
import com.wishconnect.domain.scholarship.util.MatchProfile;
import com.wishconnect.domain.user.entity.UserProfile;
import com.wishconnect.domain.user.repository.UserFamilyTypeRepository;
import com.wishconnect.domain.user.repository.UserInterestRepository;
import com.wishconnect.domain.user.repository.UserProfileRepository;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 변환 → 조건 판정 → 최종 판정을 묶는다. 목록·건수·상세·홈·달력·알림이 모두 여기를 거친다. */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ScholarshipEligibilityService {

	private final ScholarshipConditionRepository scholarshipConditionRepository;
	private final UserProfileRepository userProfileRepository;
	private final UserFamilyTypeRepository userFamilyTypeRepository;
	private final UserInterestRepository userInterestRepository;
	private final EligibilityCriteriaAssembler assembler;
	private final ConditionJudge conditionJudge;
	private final EligibilityEvaluator evaluator;

	/** 개인 판정에 쓸 프로필. 비로그인이거나 온보딩을 끝내지 않았으면 비어 있다. */
	public Optional<MatchProfile> findPersonalProfile(UUID userId) {
		if (userId == null) {
			return Optional.empty();
		}
		return userProfileRepository.findByUserId(userId)
				.filter(UserProfile::isOnboardingCompleted)
				.map(profile -> MatchProfile.of(profile,
						userFamilyTypeRepository.findAllByUserProfile_User_Id(userId),
						userInterestRepository.findAllByUserProfile_User_Id(userId)));
	}

	/** 여러 공고를 판정한다. 조건은 한 번에 읽는다. 키는 공고 id. */
	public Map<Long, EligibilityAssessment> assessAll(List<Scholarship> scholarships, MatchProfile profile) {
		if (scholarships.isEmpty()) {
			return Map.of();
		}
		Map<Long, List<ScholarshipCondition>> rows =
				scholarshipConditionRepository.findAllByScholarshipIn(scholarships).stream()
						.collect(Collectors.groupingBy(row -> row.getScholarship().getId()));
		return scholarships.stream().collect(Collectors.toMap(Scholarship::getId,
				scholarship -> assess(scholarship, rows.getOrDefault(scholarship.getId(), List.of()), profile),
				(first, second) -> first));
	}

	public EligibilityAssessment assess(Scholarship scholarship, List<ScholarshipCondition> rows,
			MatchProfile profile) {
		EligibilityCriteria criteria = assembler.assemble(scholarship, rows);
		if (scholarship.isCombined() && criteria.routes().isEmpty()) {
			// 조건이 어느 장학금의 것인지 알 수 없다. 한 사람에게 모두 걸면 지원 가능한 학생까지 떨어뜨린다.
			EligibilityCriteria unresolved = new EligibilityCriteria(DataStatus.REVIEW_REQUIRED, null,
					criteria.commonConditions(), List.of());
			return new EligibilityAssessment(unresolved, evaluator.evaluate(unresolved,
					judgeEach(unresolved, condition -> unknown(condition, UnknownReason.SOURCE_UNVERIFIED))), rows);
		}
		return new EligibilityAssessment(criteria, evaluator.evaluate(criteria,
				judgeEach(criteria, condition -> conditionJudge.judge(condition, profile))), rows);
	}

	/** 개인 판정 없이 조건만 펼친다. 최종 상태는 null, 조건은 모두 판정 불가다. */
	public EligibilityAssessment describe(Scholarship scholarship, List<ScholarshipCondition> rows) {
		EligibilityCriteria criteria = assembler.assemble(scholarship, rows);
		return new EligibilityAssessment(criteria, new EligibilityDecision(null, List.of(),
				judgeEach(criteria, condition -> unknown(condition, UnknownReason.MISSING_PROFILE))), rows);
	}

	private static List<ConditionJudgement> judgeEach(EligibilityCriteria criteria,
			Function<Condition, ConditionJudgement> judge) {
		return Stream.concat(criteria.commonConditions().stream(),
				criteria.routes().stream().flatMap(route -> route.conditions().stream())).map(judge).toList();
	}

	private static ConditionJudgement unknown(Condition condition, UnknownReason reason) {
		return new ConditionJudgement(condition.conditionId(), Result.UNKNOWN, reason);
	}
}
