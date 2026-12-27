package com.wishconnect.domain.scholarship.util;

import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.Condition;
import com.wishconnect.domain.scholarship.eligibility.EligibilityDecision;
import com.wishconnect.domain.scholarship.eligibility.EligibilityDecision.ConditionJudgement;
import com.wishconnect.domain.scholarship.eligibility.EligibilityDecision.Result;
import com.wishconnect.domain.scholarship.eligibility.EligibilityDecision.Status;
import com.wishconnect.domain.scholarship.entity.ConditionNecessity;
import com.wishconnect.domain.scholarship.entity.ConditionType;
import com.wishconnect.domain.scholarship.entity.Scholarship;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * 지원 자격이 확인된 공고의 추천 순서를 정한다.
 *
 * <p>자격 판정은 {@link EligibilityDecision} 이 끝냈다. 필수 조건은 이미 걸러졌으므로 점수에 다시
 * 넣지 않는다. 확인하지 못했거나 자격이 없는 공고에는 점수를 주지 않는다({@link Score#NONE}).
 *
 * <p>배점은 아래 상수에만 있다. 숫자를 바꾸면 {@link #RANKER_VERSION} 도 올린다.
 */
public final class ScholarshipRanker {

	/** 점수식 판. 행동 기록에 함께 남겨, 판을 올린 뒤 지표가 움직였는지 비교한다. */
	public static final String RANKER_VERSION = "v3";

	// ---------- 배점 (합계 100) ----------

	/** 충족한 우대 조건 하나당 점수와 상한. 모르거나 맞지 않는 우대 조건은 0점이다. */
	private static final int PREFERRED_EACH = 20;
	private static final int PREFERRED_MAX = 40;

	/** 관심 지원분야가 공고의 지원 성격과 일치할 때. */
	private static final int INTEREST = 30;

	/** 공고에 채워진 정보. 합계 20. */
	private static final int TRUST_END_DATE = 8;
	private static final int TRUST_SUBMISSION_CHANNEL = 8;
	private static final int TRUST_ESSAY = 2;
	private static final int TRUST_INTERVIEW = 2;

	private static final int DEADLINE_MAX = 10;

	// ---------- 기준 ----------

	/** 이 안에 마감하면 임박으로 본다. */
	private static final int DEADLINE_SOON_DAYS = 7;

	/** 공고 정보 점수가 이 이하면 직접 확인하라고 알린다. */
	private static final int LOW_TRUST = 6;

	/** 한 기관이 연속으로 차지할 수 있는 최대 칸. */
	private static final int SAME_PROVIDER_RUN = 2;

	private ScholarshipRanker() {
	}

	/** 점수와 그 구성. 구성을 남겨야 추천 이유를 지어내지 않고 쓸 수 있다. */
	public record Score(int total, int preferred, int interest, int trust, int deadline) {

		/** 자격을 확인하지 못했거나 자격이 없는 공고. */
		public static final Score NONE = new Score(0, 0, 0, 0, 0);

		/** 사용자에게 보여줄 한 줄. 0점짜리 조각은 말하지 않는다. */
		public List<String> reasons() {
			List<String> reasons = new ArrayList<>();
			if (deadline > 0) {
				reasons.add("곧 마감합니다");
			}
			if (trust <= LOW_TRUST) {
				reasons.add("공고에 정보가 적어 직접 확인이 필요합니다");
			}
			return reasons;
		}
	}

	public static Score score(Scholarship scholarship, EligibilityCriteria criteria,
			EligibilityDecision decision, Long dDay) {
		if (decision.eligibilityStatus() != Status.ELIGIBLE) {
			return Score.NONE;
		}
		List<Condition> matchedPreferred = matchedPreferred(criteria, decision);
		// 지원 성격은 자격이 아니라 취향이다. 우대에서도 세면 같은 사실로 두 번 가점한다.
		long preferredCount = matchedPreferred.stream()
				.filter(condition -> condition.type() != ConditionType.FINANCIAL_AID_TYPE).count();
		int preferred = (int) Math.min(PREFERRED_EACH * preferredCount, PREFERRED_MAX);
		int interest = preferredCount < matchedPreferred.size() ? INTEREST : 0;
		int trust = trustScore(scholarship);
		int deadline = deadlineScore(dDay);
		return new Score(preferred + interest + trust + deadline, preferred, interest, trust, deadline);
	}

	/** 공통 조건과 내가 충족한 전형에서 맞은 우대 조건. 다른 전형의 우대는 받을 수 없으므로 세지 않는다. */
	private static List<Condition> matchedPreferred(EligibilityCriteria criteria, EligibilityDecision decision) {
		Set<String> matchedIds = decision.conditionJudgements().stream()
				.filter(judgement -> judgement.result() == Result.MATCH)
				.map(ConditionJudgement::conditionId)
				.collect(Collectors.toSet());
		Stream<Condition> routeConditions = criteria.routes().stream()
				.filter(route -> decision.matchedRouteIds().contains(route.routeId()))
				.flatMap(route -> route.conditions().stream());
		return Stream.concat(criteria.commonConditions().stream(), routeConditions)
				.filter(condition -> condition.necessity() == ConditionNecessity.PREFERRED)
				.filter(condition -> matchedIds.contains(condition.conditionId()))
				.toList();
	}

	/** 사용자가 판단할 재료가 공고에 얼마나 있는지 본다. */
	private static int trustScore(Scholarship scholarship) {
		int score = 0;
		if (scholarship.getApplicationEndAt() != null) {
			score += TRUST_END_DATE;
		}
		if (scholarship.getSubmissionChannel() != null) {
			score += TRUST_SUBMISSION_CHANNEL;
		}
		// 자소서·면접은 "필요 없음" 도 정보다. 판단이 끝났다는 뜻이라 값이 있기만 하면 쳐 준다.
		if (scholarship.getEssayRequirement() != null) {
			score += TRUST_ESSAY;
		}
		if (scholarship.getInterviewRequirement() != null) {
			score += TRUST_INTERVIEW;
		}
		return score;
	}

	private static int deadlineScore(Long dDay) {
		if (dDay == null || dDay < 0 || dDay > DEADLINE_SOON_DAYS) {
			return 0;
		}
		// 하루 남은 것이 이레 남은 것보다 급하다.
		return (int) Math.round((double) DEADLINE_MAX * (DEADLINE_SOON_DAYS - dDay) / DEADLINE_SOON_DAYS);
	}

	/**
	 * 같은 기관이 연달아 오지 않게 흩는다.
	 *
	 * <p>점수순으로만 두면 한 학교 공고가 화면을 통째로 덮는다. 인천대는 학과마다 근로장학을
	 * 따로 올려서, 상위 열 칸이 전부 인천대인 일이 실제로 생긴다. 뒤로 밀린 것들은 순서를
	 * 유지한 채 다음 자리로 미룬다 — 점수를 바꾸지는 않는다.
	 */
	public static <T> List<T> diversify(List<T> ranked, java.util.function.Function<T, String> providerOf) {
		if (ranked.size() <= SAME_PROVIDER_RUN) {
			return ranked;
		}
		List<T> remaining = new ArrayList<>(ranked);
		List<T> result = new ArrayList<>(ranked.size());
		Map<String, Integer> run = new HashMap<>();
		String previous = null;

		while (!remaining.isEmpty()) {
			int picked = 0;
			for (int i = 0; i < remaining.size(); i++) {
				String provider = providerOf.apply(remaining.get(i));
				boolean sameRun = provider != null && provider.equals(previous)
						&& run.getOrDefault(provider, 0) >= SAME_PROVIDER_RUN;
				if (!sameRun) {
					picked = i;
					break;
				}
			}
			T next = remaining.remove(picked);
			String provider = providerOf.apply(next);
			run.put(provider, provider != null && provider.equals(previous)
					? run.getOrDefault(provider, 0) + 1 : 1);
			previous = provider;
			result.add(next);
		}
		return result;
	}
}
