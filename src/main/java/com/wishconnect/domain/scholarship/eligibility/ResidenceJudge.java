package com.wishconnect.domain.scholarship.eligibility;

import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.Residence;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.ResidenceBasis;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.ResidenceSubject;
import com.wishconnect.domain.scholarship.eligibility.EligibilityDecision.Result;
import com.wishconnect.domain.scholarship.eligibility.EligibilityDecision.UnknownReason;
import com.wishconnect.domain.scholarship.util.MatchProfile;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 거주 조건을 판정한다. 프로필에는 본인의 현재 거주지역 하나만 있다.
 *
 * <p>주민등록지, 출신지, 보호자 주소, 거주 시작일은 거주지역으로 대신하지 않는다. 그래서 기간 조건은
 * 현재 그 지역에 살지 않을 때의 불충족만 확정할 수 있고, 판정 시점의 날짜가 필요하지 않다.
 */
@Component
@RequiredArgsConstructor
class ResidenceJudge {

	private final MembershipJudge membershipJudge;

	Outcome judge(Residence residence, MatchProfile profile) {
		if (residence.subject() == null || residence.basis() == null
				|| (residence.minMonths() != null && residence.minMonths() <= 0)) {
			return Outcome.unknown(UnknownReason.SOURCE_UNVERIFIED);
		}
		Outcome current = membershipJudge.anyOf(residence.regions(), profile);
		if (current.unknownReason() == UnknownReason.SOURCE_UNVERIFIED) {
			return current;
		}
		if (residence.subject() != ResidenceSubject.APPLICANT || residence.basis() != ResidenceBasis.RESIDENCE) {
			return Outcome.unknown(UnknownReason.MISSING_PROFILE);
		}
		boolean needsDuration = residence.minMonths() != null || residence.continuousSince() != null;
		return needsDuration && current.result() == Result.MATCH
				? Outcome.unknown(UnknownReason.MISSING_PROFILE) : current;
	}
}
