package com.wishconnect.domain.scholarship.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.wishconnect.domain.application.entity.EssayStatus;
import com.wishconnect.domain.application.repository.EssayRepository;
import com.wishconnect.domain.scholarship.dto.ScholarshipRecheckHoldResponse;
import com.wishconnect.domain.scholarship.dto.ScholarshipRecheckHoldResponse.Skipped;
import com.wishconnect.domain.scholarship.dto.ScholarshipRecheckResponse;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.DataStatus;
import com.wishconnect.domain.scholarship.entity.RecruitmentStatus;
import com.wishconnect.domain.scholarship.entity.Scholarship;
import com.wishconnect.domain.scholarship.entity.ScholarshipType;
import com.wishconnect.domain.scholarship.entity.TargetSchoolScope;
import com.wishconnect.domain.scholarship.repository.ScholarshipRepository;
import com.wishconnect.domain.scholarship.repository.ScrapRepository;
import com.wishconnect.global.exception.CustomException;
import com.wishconnect.support.JpqlValidator;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("공개된 공고 재점검")
class ScholarshipRecheckServiceTest {

	@Mock private ScholarshipRepository scholarshipRepository;
	@Mock private ScrapRepository scrapRepository;
	@Mock private EssayRepository essayRepository;
	private ScholarshipRecheckService service;
	private final Scholarship unknown = scholarship(1L);
	private final Scholarship reviewed = scholarship(2L);
	private final Scholarship held = scholarship(3L);

	@BeforeEach
	void setUp() {
		service = new ScholarshipRecheckService(scholarshipRepository, scrapRepository, essayRepository);
		reviewed.changeTargetSchools(TargetSchoolScope.NATIONWIDE, List.of(), "전국 대학");
		reviewed.changeEligibilityDataStatus(DataStatus.EXTRACTED, null);
		held.holdForReview();
		given(scholarshipRepository.findAllById(any())).willReturn(List.of(unknown, reviewed, held));
		given(scrapRepository.countGroupByScholarship(List.of(1L))).willReturn(rows(1L, 4L));
		given(essayRepository.countGroupByScholarshipExcludingStatus(List.of(1L), EssayStatus.COMPLETED))
				.willReturn(rows(1L, 2L));
	}

	private static List<Object[]> rows(Long id, Long count) {
		return List.<Object[]>of(new Object[] {id, count});
	}

	private static Scholarship scholarship(Long id) {
		Scholarship value = Scholarship.builder().title("공고 " + id).scholarshipType(ScholarshipType.EXTERNAL)
				.recruitmentStatus(RecruitmentStatus.OPEN).build();
		ReflectionTestUtils.setField(value, "id", id);
		value.releaseReviewHold();
		return value;
	}

	@Test
	@DisplayName("미리보기는 영향받는 스크랩·자소서 수와 건너뛸 공고를 알려 주고 아무것도 바꾸지 않는다")
	void previewChangesNothing() {
		ScholarshipRecheckHoldResponse result = service.hold(List.of(1L, 2L, 3L, 4L, 1L), true);

		assertThat(result.dryRun()).isTrue();
		assertThat(result.held()).extracting(ScholarshipRecheckResponse.Item::scholarshipId).containsExactly(1L);
		assertThat(result.scrapCount()).isEqualTo(4);
		assertThat(result.openEssayCount()).isEqualTo(2);
		assertThat(result.skipped()).containsExactly(new Skipped(2L, "NO_ISSUE"), new Skipped(3L, "ALREADY_HELD"),
				new Skipped(4L, "NOT_FOUND"));
		assertThat(unknown.isReviewHeld()).isFalse();
	}

	@Test
	@DisplayName("실행하면 자격 정보가 빠진 공고만 검수 대기로 돌리고 검수를 마친 공고는 그대로 둔다")
	void holdsOnlySelectedWithIssues() {
		service.hold(List.of(1L, 2L), false);

		assertThat(unknown.isReviewHeld()).isTrue();
		assertThat(reviewed.isReviewHeld()).isFalse();
	}

	@Test
	@DisplayName("목록은 두 사유의 건수와 사유 코드를 함께 준다")
	@SuppressWarnings("unchecked")
	void listsWithCounts() {
		given(scholarshipRepository.findAll(any(Specification.class), any(Pageable.class)))
				.willReturn(new PageImpl<>(List.of(unknown)));
		given(scholarshipRepository.count(any(Specification.class))).willReturn(7L, 9L);

		ScholarshipRecheckResponse result = service.list("TARGET_SCHOOL_UNKNOWN", true, 0, 20);

		assertThat(result.targetSchoolUnknownCount()).isEqualTo(7);
		assertThat(result.reviewRequiredCount()).isEqualTo(9);
		assertThat(result.items().getContent().get(0).issues())
				.containsExactly("TARGET_SCHOOL_UNKNOWN", "ELIGIBILITY_REVIEW_REQUIRED");
		// 목 저장소는 속성 이름이 틀려도 통과하므로 조회 조건을 실제 엔티티 정보로 해석해 본다.
		ArgumentCaptor<Specification<Scholarship>> specs = ArgumentCaptor.forClass(Specification.class);
		verify(scholarshipRepository, times(2)).count(specs.capture());
		try (JpqlValidator validator = new JpqlValidator()) {
			specs.getAllValues().forEach(spec -> validator.validate(Scholarship.class, spec));
		}
		assertThatThrownBy(() -> service.list("OTHER", true, 0, 20)).isInstanceOf(CustomException.class);
	}
}
