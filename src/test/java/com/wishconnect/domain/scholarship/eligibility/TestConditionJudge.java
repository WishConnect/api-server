package com.wishconnect.domain.scholarship.eligibility;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

import com.wishconnect.domain.common.repository.MajorRepository;
import com.wishconnect.domain.common.repository.RegionRepository;
import java.util.List;
import org.mockito.quality.Strictness;

/** 화면 테스트에 쓰는 실제 조건 판정. 마스터 조회만 가상 데이터로 대신한다. */
public final class TestConditionJudge {

	private TestConditionJudge() {
	}

	public static ConditionJudge create() {
		RegionRepository regions = mock(RegionRepository.class, withSettings().strictness(Strictness.LENIENT));
		when(regions.findById(any())).thenAnswer(invocation ->
				List.of(EligibilityFixtures.SEOUL, EligibilityFixtures.BUSAN).stream()
						.filter(region -> region.getId().equals(invocation.getArgument(0))).findFirst());
		return ConditionJudgeFixtures.judge(mock(MajorRepository.class), regions);
	}
}
