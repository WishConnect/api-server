package com.wishconnect.domain.scholarship.eligibility;

import com.wishconnect.domain.scholarship.eligibility.EligibilityDecision.Result;
import com.wishconnect.domain.scholarship.eligibility.EligibilityDecision.UnknownReason;
import java.util.Objects;

/** 조건 ID를 붙이기 전의 판정 결과. 사유는 UNKNOWN에만 있고, UNKNOWN에는 반드시 있다. */
record Outcome(Result result, UnknownReason unknownReason) {

	static final Outcome MATCH = new Outcome(Result.MATCH, null);
	static final Outcome MISMATCH = new Outcome(Result.MISMATCH, null);

	Outcome {
		Objects.requireNonNull(result, "result");
		if ((result == Result.UNKNOWN) != (unknownReason != null)) {
			throw new IllegalArgumentException("사유는 UNKNOWN에만 있어야 한다");
		}
	}

	static Outcome unknown(UnknownReason reason) {
		return new Outcome(Result.UNKNOWN, reason);
	}

	static Outcome of(boolean satisfied) {
		return satisfied ? MATCH : MISMATCH;
	}
}
