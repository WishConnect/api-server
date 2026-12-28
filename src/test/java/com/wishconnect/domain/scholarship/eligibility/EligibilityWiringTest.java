package com.wishconnect.domain.scholarship.eligibility;

import static org.assertj.core.api.Assertions.assertThat;

import com.wishconnect.domain.common.repository.MajorRepository;
import com.wishconnect.domain.common.repository.RegionRepository;
import com.wishconnect.domain.scholarship.repository.ScholarshipConditionRepository;
import com.wishconnect.domain.user.repository.UserFamilyTypeRepository;
import com.wishconnect.domain.user.repository.UserInterestRepository;
import com.wishconnect.domain.user.repository.UserProfileRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;

/**
 * 변환·조건 판정·최종 판정·판정 서비스가 스프링에서 함께 뜨는지 본다. DB 는 쓰지 않는다.
 *
 * <p>구현 빈이 없거나 둘이면 서버가 뜨지 않는데, 단위 테스트는 직접 생성하므로 이를 잡지 못한다.
 */
class EligibilityWiringTest {

	/** 실제 컴포넌트 스캔과 같은 방식으로 자격 판정 패키지의 빈을 찾는다. */
	@Configuration
	@ComponentScan(basePackageClasses = ScholarshipEligibilityService.class)
	static class EligibilityPackage {
	}

	private final ApplicationContextRunner runner = new ApplicationContextRunner()
			.withUserConfiguration(EligibilityPackage.class)
			.withBean(ScholarshipConditionRepository.class, () -> Mockito.mock(ScholarshipConditionRepository.class))
			.withBean(UserProfileRepository.class, () -> Mockito.mock(UserProfileRepository.class))
			.withBean(UserFamilyTypeRepository.class, () -> Mockito.mock(UserFamilyTypeRepository.class))
			.withBean(UserInterestRepository.class, () -> Mockito.mock(UserInterestRepository.class))
			.withBean(MajorRepository.class, () -> Mockito.mock(MajorRepository.class))
			.withBean(RegionRepository.class, () -> Mockito.mock(RegionRepository.class));

	@Test
	@DisplayName("단계마다 구현 빈이 정확히 하나이고 판정 서비스가 뜬다")
	void startsWithExactlyOneImplementationEach() {
		runner.run(context -> assertThat(context)
				.hasNotFailed()
				.hasSingleBean(EligibilityCriteriaAssembler.class)
				.hasSingleBean(ConditionJudge.class)
				.hasSingleBean(EligibilityEvaluator.class)
				.hasSingleBean(ScholarshipEligibilityService.class));
	}

	@Test
	@DisplayName("같은 단계의 구현 빈이 둘이면 뜨지 않는다")
	void failsWithTwoImplementations() {
		runner.withBean("anotherJudge", ConditionJudge.class, () -> Mockito.mock(ConditionJudge.class))
				.run(context -> assertThat(context).hasFailed());
	}
}
