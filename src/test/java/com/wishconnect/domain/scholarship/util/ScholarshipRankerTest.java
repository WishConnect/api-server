package com.wishconnect.domain.scholarship.util;

import static org.assertj.core.api.Assertions.assertThat;

import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.ApplicationRoute;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.Condition;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.DataStatus;
import com.wishconnect.domain.scholarship.eligibility.EligibilityDecision;
import com.wishconnect.domain.scholarship.eligibility.EligibilityDecision.ConditionJudgement;
import com.wishconnect.domain.scholarship.eligibility.EligibilityDecision.Result;
import com.wishconnect.domain.scholarship.eligibility.EligibilityDecision.Status;
import com.wishconnect.domain.scholarship.eligibility.EligibilityDecision.UnknownReason;
import com.wishconnect.domain.scholarship.entity.ConditionNecessity;
import com.wishconnect.domain.scholarship.entity.ConditionType;
import com.wishconnect.domain.scholarship.entity.Scholarship;
import com.wishconnect.domain.scholarship.util.ScholarshipRanker.Score;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * 추천 순서.
 *
 * <p>고정하려는 성질은 셋이다. <b>자격이 확인된 공고만 점수를 받는다</b>, <b>실제로 충족한 우대만
 * 가점한다</b>, 그리고 <b>한 기관이 화면을 덮지 않는다.</b>
 */
class ScholarshipRankerTest {

	private static final EligibilityCriteria REQUIRED_ONLY = criteria(required("gpa"));

	private static Scholarship bare() {
		return Scholarship.builder().title("공고").build();
	}

	private static Scholarship filled() {
		return Scholarship.builder()
				.title("공고")
				.applicationEndAt(LocalDateTime.now().plusDays(20))
				.build();
	}

	private static Condition required(String id) {
		return new Condition(id, ConditionType.ACADEMIC_CRITERIA, ConditionNecessity.REQUIRED, null, null);
	}

	private static Condition preferred(String id, ConditionType type) {
		return new Condition(id, type, ConditionNecessity.PREFERRED, null, null);
	}

	private static EligibilityCriteria criteria(Condition... common) {
		return new EligibilityCriteria(DataStatus.EXTRACTED, null, List.of(common), List.of());
	}

	private static ConditionJudgement judged(String id, Result result) {
		return new ConditionJudgement(id, result, result == Result.UNKNOWN ? UnknownReason.MISSING_PROFILE : null);
	}

	private static EligibilityDecision decision(Status status, ConditionJudgement... judgements) {
		return new EligibilityDecision(status, List.of(), Arrays.asList(judgements));
	}

	private static Score eligible(Scholarship scholarship, Long dDay) {
		return ScholarshipRanker.score(scholarship, REQUIRED_ONLY,
				decision(Status.ELIGIBLE, judged("gpa", Result.MATCH)), dDay);
	}

	@ParameterizedTest
	@EnumSource(value = Status.class, names = "ELIGIBLE", mode = EnumSource.Mode.EXCLUDE)
	@DisplayName("자격이 확인되지 않은 공고는 우대·관심·마감이 모두 맞아도 0점이다")
	void onlyEligibleIsScored(Status status) {
		EligibilityCriteria criteria = criteria(required("gpa"), preferred("region", ConditionType.REGION_RESIDENCY),
				preferred("aid", ConditionType.FINANCIAL_AID_TYPE));

		assertThat(ScholarshipRanker.score(filled(), criteria, decision(status, judged("gpa", Result.UNKNOWN),
				judged("region", Result.MATCH), judged("aid", Result.MATCH)), 1L)).isEqualTo(Score.NONE);
	}

	@Test
	@DisplayName("필수 조건은 몇 개를 충족해도 가점하지 않는다")
	void requiredGivesNoScore() {
		Score one = eligible(filled(), 20L);
		Score two = ScholarshipRanker.score(filled(), criteria(required("gpa"), required("income")),
				decision(Status.ELIGIBLE, judged("gpa", Result.MATCH), judged("income", Result.MATCH)), 20L);

		assertThat(two).isEqualTo(one);
		assertThat(one.preferred()).isZero();
	}

	@Test
	@DisplayName("우대 조건은 충족한 것만 가점하고, 모르거나 맞지 않으면 0점이다")
	void onlyMatchedPreferredCounts() {
		EligibilityCriteria criteria = criteria(required("gpa"), preferred("a", ConditionType.REGION_RESIDENCY),
				preferred("b", ConditionType.INCOME_CRITERIA), preferred("c", ConditionType.GRADE_LEVEL));

		assertThat(preferredScore(criteria, Result.MISMATCH, Result.UNKNOWN, Result.UNKNOWN)).isZero();
		assertThat(preferredScore(criteria, Result.MATCH, Result.MISMATCH, Result.UNKNOWN)).isEqualTo(20);
		assertThat(preferredScore(criteria, Result.MATCH, Result.MATCH, Result.UNKNOWN)).isEqualTo(40);
		assertThat(preferredScore(criteria, Result.MATCH, Result.MATCH, Result.MATCH)).isEqualTo(40);
	}

	private static int preferredScore(EligibilityCriteria criteria, Result a, Result b, Result c) {
		return ScholarshipRanker.score(filled(), criteria, decision(Status.ELIGIBLE, judged("gpa", Result.MATCH),
				judged("a", a), judged("b", b), judged("c", c)), 20L).preferred();
	}

	@Test
	@DisplayName("지원 성격이 관심 분야와 맞으면 관심 점수만 주고 우대로 또 세지 않는다")
	void interestIsNotCountedTwice() {
		EligibilityCriteria criteria = criteria(required("gpa"), preferred("aid", ConditionType.FINANCIAL_AID_TYPE));

		Score hit = ScholarshipRanker.score(filled(), criteria, decision(Status.ELIGIBLE,
				judged("gpa", Result.MATCH), judged("aid", Result.MATCH)), 20L);
		Score miss = ScholarshipRanker.score(filled(), criteria, decision(Status.ELIGIBLE,
				judged("gpa", Result.MATCH), judged("aid", Result.MISMATCH)), 20L);

		assertThat(hit.interest()).isEqualTo(30);
		assertThat(hit.preferred()).isZero();
		assertThat(miss.interest()).isZero();
	}

	@Test
	@DisplayName("전형이 여러 개면 충족한 전형의 우대만 가점한다")
	void onlyMatchedRoutePreferredCounts() {
		EligibilityCriteria criteria = new EligibilityCriteria(DataStatus.EXTRACTED, null, List.of(), List.of(
				new ApplicationRoute("A", "전형 A", List.of(required("a"), preferred("pa", ConditionType.GRADE_LEVEL))),
				new ApplicationRoute("B", "전형 B", List.of(required("b"), preferred("pb", ConditionType.GRADE_LEVEL)))));
		List<ConditionJudgement> judgements = List.of(judged("a", Result.MISMATCH), judged("pa", Result.MATCH),
				judged("b", Result.MATCH), judged("pb", Result.MISMATCH));

		assertThat(ScholarshipRanker.score(filled(), criteria,
				new EligibilityDecision(Status.ELIGIBLE, List.of("B"), judgements), 20L).preferred()).isZero();
	}

	@Test
	@DisplayName("마감일도 제출 방법도 없는 공고는 공고 정보 점수를 못 받는다")
	void emptyNoticeScoresNoTrust() {
		Score score = eligible(bare(), null);

		assertThat(score.trust()).isZero();
		assertThat(score.total()).isZero();
	}

	@Test
	@DisplayName("자격이 같으면 채워진 공고가 정보 없는 공고보다 앞선다")
	void filledNoticeOutranksEmptyOne() {
		assertThat(eligible(filled(), 20L).total()).isGreaterThan(eligible(bare(), null).total());
	}

	@Test
	@DisplayName("마감이 가까울수록 점수가 커진다")
	void closerDeadlineScoresHigher() {
		assertThat(eligible(filled(), 1L).deadline()).isGreaterThan(eligible(filled(), 7L).deadline());
		assertThat(eligible(filled(), 30L).deadline()).isZero();
	}

	@Test
	@DisplayName("같은 기관이 세 번 연달아 오지 않는다")
	void spreadsSameProvider() {
		// 인천대는 학과마다 근로장학을 따로 올려서, 점수순으로만 두면 상위가 전부 한 학교가 된다.
		List<String> ranked = List.of("인천대", "인천대", "인천대", "인천대", "연세대", "고려대");

		List<String> spread = ScholarshipRanker.diversify(ranked, provider -> provider);

		assertThat(spread).hasSize(6).containsAll(ranked);
		for (int i = 0; i + 2 < spread.size(); i++) {
			assertThat(List.of(spread.get(i), spread.get(i + 1), spread.get(i + 2)))
					.as("%d번째부터 같은 기관 셋이 연달아 온다", i)
					.doesNotContainSequence("인천대", "인천대", "인천대");
		}
	}

	@Test
	@DisplayName("흩을 것이 없으면 순서를 그대로 둔다")
	void keepsOrderWhenNoRun() {
		List<String> ranked = List.of("연세대", "고려대", "인천대");

		assertThat(ScholarshipRanker.diversify(ranked, provider -> provider)).isEqualTo(ranked);
	}

	@Test
	@DisplayName("점수가 낮은 이유도 사용자에게 말해 준다")
	void explainsLowTrust() {
		assertThat(ScholarshipRanker.reasons(REQUIRED_ONLY, decision(Status.ELIGIBLE), eligible(bare(), null)))
				.contains("공고에 정보가 적어 직접 확인이 필요합니다");
	}

	@Test
	@DisplayName("자격이 없는 공고에는 문구를 붙이지 않는다")
	void noReasonsForIneligible() {
		assertThat(ScholarshipRanker.reasons(REQUIRED_ONLY,
				decision(Status.INELIGIBLE, judged("gpa", Result.MISMATCH)), Score.NONE)).isEmpty();
	}

	@Test
	@DisplayName("확인 필요 공고는 모르는 필수 조건만 이유에 맞게 안내한다")
	void explainsWhatToVerify() {
		EligibilityCriteria criteria = criteria(required("gpa"),
				new Condition("income", ConditionType.INCOME_CRITERIA, ConditionNecessity.REQUIRED, null, null),
				new Condition("award", ConditionType.SPECIFIC_QUALIFICATION, ConditionNecessity.REQUIRED, null, null),
				preferred("region", ConditionType.REGION_RESIDENCY));

		assertThat(ScholarshipRanker.reasons(criteria, decision(Status.NEEDS_VERIFICATION,
				judged("gpa", Result.MATCH), judged("income", Result.UNKNOWN),
				new ConditionJudgement("award", Result.UNKNOWN, UnknownReason.UNSUPPORTED_CONDITION),
				judged("region", Result.UNKNOWN)), Score.NONE))
				.containsExactly("프로필 정보만으로는 소득 조건을 확인할 수 없습니다",
						"특정 자격 조건은 공고에서 직접 확인해 주세요");
	}

	@Test
	@DisplayName("이미 불충족이 확정된 전형의 조건은 확인하라고 하지 않는다")
	void skipsRuledOutRoute() {
		EligibilityCriteria criteria = new EligibilityCriteria(DataStatus.EXTRACTED, null, List.of(), List.of(
				new ApplicationRoute("A", "전형 A", List.of(required("a"),
						new Condition("school", ConditionType.UNIVERSITY_TYPE, ConditionNecessity.REQUIRED, null, null))),
				new ApplicationRoute("B", "전형 B", List.of(
						new Condition("major", ConditionType.MAJOR_FIELD, ConditionNecessity.REQUIRED, null, null)))));

		assertThat(ScholarshipRanker.reasons(criteria, decision(Status.NEEDS_VERIFICATION,
				judged("a", Result.UNKNOWN), judged("school", Result.MISMATCH), judged("major", Result.UNKNOWN)),
				Score.NONE)).containsExactly("프로필 정보만으로는 전공 조건을 확인할 수 없습니다");
	}
}
