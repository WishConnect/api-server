package com.wishconnect.domain.scholarship.service;

import com.wishconnect.domain.common.entity.School;
import com.wishconnect.domain.common.repository.SchoolRepository;
import com.wishconnect.domain.scholarship.dto.AdminScholarshipDetailResponse.ConditionData;
import com.wishconnect.domain.scholarship.dto.AdminScholarshipDetailResponse.EligibilityStatusData;
import com.wishconnect.domain.scholarship.dto.AdminScholarshipDetailResponse.TargetSchoolData;
import com.wishconnect.domain.scholarship.dto.ConditionCriterionData;
import com.wishconnect.domain.scholarship.dto.ConditionFieldErrorResponse;
import com.wishconnect.domain.scholarship.dto.ConditionRouteData;
import com.wishconnect.domain.scholarship.dto.EligibilityReviewBlockedResponse;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.AcademicPeriod;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.DataStatus;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.Metric;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.ResidenceBasis;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.ResidenceSubject;
import com.wishconnect.domain.scholarship.eligibility.StoredEligibilityCriteriaAssembler;
import com.wishconnect.domain.scholarship.entity.ConditionScope;
import com.wishconnect.domain.scholarship.entity.CriterionStatus;
import com.wishconnect.domain.scholarship.entity.TargetSchoolScope;
import com.wishconnect.global.exception.CustomDetailException;
import java.math.BigDecimal;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.times;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.wishconnect.domain.scholarship.dto.ScholarshipManualFullRequest;
import com.wishconnect.domain.scholarship.dto.TimelineItemRequest;
import com.wishconnect.domain.scholarship.entity.ConditionNecessity;
import com.wishconnect.domain.scholarship.entity.ConditionOperator;
import com.wishconnect.domain.scholarship.entity.ConditionRef;
import com.wishconnect.domain.scholarship.entity.ConditionType;
import com.wishconnect.domain.scholarship.entity.ParseStatus;
import com.wishconnect.domain.scholarship.entity.RawScholarship;
import com.wishconnect.domain.scholarship.entity.RecruitmentStatus;
import com.wishconnect.domain.scholarship.entity.RequirementLevel;
import com.wishconnect.domain.scholarship.entity.Scholarship;
import com.wishconnect.domain.scholarship.entity.ScholarshipCondition;
import com.wishconnect.domain.scholarship.entity.ScholarshipDocument;
import com.wishconnect.domain.scholarship.entity.ScholarshipTimeline;
import com.wishconnect.domain.scholarship.entity.ScholarshipType;
import com.wishconnect.domain.scholarship.entity.SubmissionChannel;
import com.wishconnect.domain.scholarship.entity.TimelineDateType;
import com.wishconnect.domain.scholarship.entity.TimelineOrigin;
import com.wishconnect.domain.scholarship.entity.TimelineStageCode;
import com.wishconnect.domain.scholarship.repository.RawScholarshipRepository;
import com.wishconnect.domain.scholarship.repository.ScholarshipConditionRepository;
import com.wishconnect.domain.scholarship.repository.ScholarshipDocumentRepository;
import com.wishconnect.domain.scholarship.repository.ScholarshipRepository;
import com.wishconnect.domain.scholarship.repository.ScholarshipTimelineRepository;
import com.wishconnect.global.exception.CustomException;
import com.wishconnect.global.exception.ErrorCode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
@DisplayName("장학금 통합 수기 등록 저장")
class ScholarshipManualAggregateStoreTest {

	@Mock private ScholarshipRepository scholarshipRepository;
	@Mock private RawScholarshipRepository rawScholarshipRepository;
	@Mock private ScholarshipConditionRepository scholarshipConditionRepository;
	@Mock private ScholarshipDocumentRepository scholarshipDocumentRepository;
	@Mock private ScholarshipTimelineRepository scholarshipTimelineRepository;
	@Mock private ConditionRefResolver conditionRefResolver;
	@Mock private SchoolRepository schoolRepository;

	private ScholarshipManualAggregateStore store;

	@BeforeEach
	void setUp() {
		store = new ScholarshipManualAggregateStore(
				scholarshipRepository, rawScholarshipRepository, scholarshipConditionRepository,
				scholarshipDocumentRepository, scholarshipTimelineRepository, conditionRefResolver,
				new ScholarshipEligibilityEditor(schoolRepository, new StoredEligibilityCriteriaAssembler()),
				new ObjectMapper().findAndRegisterModules());
	}

	@Test
	@DisplayName("장학금·원문·조건참조·서류를 한 묶음으로 저장한다")
	void savesAggregate() {
		ScholarshipManualFullRequest request = request(
				LocalDateTime.of(2026, 8, 19, 0, 0), LocalDateTime.of(2026, 9, 4, 23, 59));
		given(scholarshipRepository.save(any())).willAnswer(invocation -> {
			Scholarship value = invocation.getArgument(0);
			ReflectionTestUtils.setField(value, "id", 101L);
			return value;
		});
		given(rawScholarshipRepository.save(any())).willAnswer(invocation -> {
			RawScholarship value = invocation.getArgument(0);
			ReflectionTestUtils.setField(value, "id", 201L);
			return value;
		});
		given(conditionRefResolver.resolve(ConditionType.REGION_RESIDENCY, List.of("서울 광진구")))
				.willReturn(Set.of(ConditionRef.ofId(17L)));

		ScholarshipManualAggregateStore.SavedAggregate saved = store.create(request);

		assertThat(saved.scholarshipId()).isEqualTo(101L);
		assertThat(saved.rawScholarshipId()).isEqualTo(201L);
		assertThat(saved.conditionCount()).isEqualTo(1);
		assertThat(saved.conditionRefCount()).isEqualTo(1);
		assertThat(saved.documentCount()).isEqualTo(1);

		ArgumentCaptor<RawScholarship> rawCaptor = ArgumentCaptor.forClass(RawScholarship.class);
		verify(rawScholarshipRepository).save(rawCaptor.capture());
		assertThat(rawCaptor.getValue().getSource()).isEqualTo("MANUAL");
		assertThat(rawCaptor.getValue().getParseStatus()).isEqualTo(ParseStatus.PARSED);
		assertThat(rawCaptor.getValue().getRawJson()).containsEntry("title", "건국희망 장학");

		ArgumentCaptor<ScholarshipCondition> conditionCaptor = ArgumentCaptor.forClass(ScholarshipCondition.class);
		verify(scholarshipConditionRepository).save(conditionCaptor.capture());
		assertThat(conditionCaptor.getValue().getRefs()).containsExactly(ConditionRef.ofId(17L));
		assertThat(conditionCaptor.getValue().isAutoExtracted()).isTrue();

		ArgumentCaptor<ScholarshipDocument> documentCaptor = ArgumentCaptor.forClass(ScholarshipDocument.class);
		verify(scholarshipDocumentRepository).save(documentCaptor.capture());
		assertThat(documentCaptor.getValue().getDownloadUrl()).isEqualTo("https://example.com/form.pdf");
	}

	@Test
	@DisplayName("종료일이 시작일보다 빠르면 아무것도 저장하지 않는다")
	void rejectsInvalidPeriod() {
		ScholarshipManualFullRequest request = request(
				LocalDateTime.of(2026, 9, 4, 0, 0), LocalDateTime.of(2026, 8, 19, 0, 0));

		assertThatThrownBy(() -> store.create(request))
				.isInstanceOf(CustomException.class)
				.extracting("errorCode").isEqualTo(ErrorCode.INVALID_APPLICATION_PERIOD);
		verify(scholarshipRepository, never()).save(any());
	}

	@Test
	@DisplayName("실패 원본을 수기 정제하면 새 장학금에 연결하고 PARSED로 바꾼다")
	void createsScholarshipFromFailedRaw() {
		RawScholarship raw = RawScholarship.builder()
				.source("UNIV_KONKUK")
				.sourceId("notice-77")
				.sourceUrl("https://example.com/77")
				.parseStatus(ParseStatus.FAILED)
				.parseError("본문 파싱 실패")
				.build();
		ReflectionTestUtils.setField(raw, "id", 77L);
		given(rawScholarshipRepository.findById(77L)).willReturn(Optional.of(raw));
		given(scholarshipRepository.save(any())).willAnswer(invocation -> {
			Scholarship value = invocation.getArgument(0);
			ReflectionTestUtils.setField(value, "id", 177L);
			return value;
		});

		ScholarshipManualAggregateStore.SavedAggregate saved = store.createFromRaw(
				77L, request(LocalDateTime.of(2026, 8, 19, 0, 0),
						LocalDateTime.of(2026, 9, 4, 23, 59)));

		assertThat(saved.scholarshipId()).isEqualTo(177L);
		assertThat(saved.rawScholarshipId()).isEqualTo(77L);
		assertThat(raw.getParseStatus()).isEqualTo(ParseStatus.PARSED);
		assertThat(raw.getScholarship().getId()).isEqualTo(177L);
	}

	@Test
	@DisplayName("통합 수정은 기본정보를 바꾸고 조건·서류를 최종 목록으로 교체한다")
	void replacesAggregateForManualEdit() {
		Scholarship existing = Scholarship.builder()
				.title("수정 전")
				.scholarshipType(ScholarshipType.EXTERNAL)
				.recruitmentStatus(RecruitmentStatus.OPEN)
				.build();
		ReflectionTestUtils.setField(existing, "id", 301L);
		given(scholarshipRepository.findById(301L)).willReturn(Optional.of(existing));
		given(conditionRefResolver.resolve(ConditionType.REGION_RESIDENCY, List.of("서울 광진구")))
				.willReturn(Set.of(ConditionRef.ofId(17L)));

		ScholarshipManualAggregateStore.SavedAggregate saved = store.update(
				301L, request(LocalDateTime.of(2026, 8, 19, 0, 0),
						LocalDateTime.of(2026, 9, 4, 23, 59)));

		assertThat(saved.scholarshipId()).isEqualTo(301L);
		assertThat(existing.getTitle()).isEqualTo("건국희망 장학");
		assertThat(existing.isVerified()).isTrue();
		verify(scholarshipConditionRepository).deleteByScholarship(existing);
		verify(scholarshipDocumentRepository).deleteByScholarship(existing);
		verify(scholarshipConditionRepository).flush();
		verify(scholarshipDocumentRepository).flush();
		verify(scholarshipConditionRepository).save(any(ScholarshipCondition.class));
		verify(scholarshipDocumentRepository).save(any(ScholarshipDocument.class));
	}

	@Test
	@DisplayName("통합 수정에서 timeline 이 null 이면 기존 일정을 지우지도 새로 쓰지도 않는다(조건·서류와 다름)")
	void keepsTimelineWhenNull() {
		Scholarship existing = existing(302L);

		store.update(302L, request(LocalDateTime.of(2026, 8, 19, 0, 0), LocalDateTime.of(2026, 9, 4, 23, 59)));

		verify(scholarshipTimelineRepository, never()).deleteByScholarship(any());
		verify(scholarshipTimelineRepository, never()).save(any());
		// 조건·서류는 null 이어도 교체 규칙 그대로
		verify(scholarshipConditionRepository).deleteByScholarship(existing);
	}

	@Test
	@DisplayName("통합 수정에서 timeline 이 [] 이면 일정을 모두 지운다")
	void deletesTimelineWhenEmpty() {
		Scholarship existing = existing(303L);

		store.update(303L, withTimeline(List.of(), null));

		verify(scholarshipTimelineRepository).deleteByScholarship(existing);
		verify(scholarshipTimelineRepository, never()).save(any());
        assertThat(existing.isTimelineLocked()).isTrue();
	}

	@Test
	@DisplayName("통합 수정에서 timeline 목록은 지운 뒤 배열 순서대로 MANUAL 로 다시 쓴다")
	void replacesTimelineWithList() {
		Scholarship existing = existing(304L);

		store.update(304L, withTimeline(List.of(
				new TimelineItemRequest("INTERVIEW", null, "SINGLE", LocalDate.of(2026, 11, 20), null,
						null, "18:00", null),
				new TimelineItemRequest("CUSTOM", "추천서 마감", "RANGE", LocalDate.of(2026, 11, 1),
						LocalDate.of(2026, 11, 5), "무시되는 문구", null, "원문 근거"),
				new TimelineItemRequest("FINAL_RESULT", " ", "TBD", null, null, "12월 중 예정", null, null)),
				null));

		org.mockito.InOrder order = org.mockito.Mockito.inOrder(scholarshipTimelineRepository);
		order.verify(scholarshipTimelineRepository).deleteByScholarship(existing);
		order.verify(scholarshipTimelineRepository).flush();
		ArgumentCaptor<ScholarshipTimeline> captor = ArgumentCaptor.forClass(ScholarshipTimeline.class);
		order.verify(scholarshipTimelineRepository, org.mockito.Mockito.times(3)).save(captor.capture());
		List<ScholarshipTimeline> saved = captor.getAllValues();
		assertThat(saved).extracting(ScholarshipTimeline::getDisplayOrder).containsExactly(0, 1, 2);
		assertThat(saved).extracting(ScholarshipTimeline::getOrigin).containsOnly(TimelineOrigin.MANUAL);
		assertThat(saved).extracting(ScholarshipTimeline::getScholarship).containsOnly(existing);
		assertThat(saved.get(0).getTitle()).isEqualTo("면접");
		assertThat(saved.get(0).getEndDate()).isEqualTo(LocalDate.of(2026, 11, 20));
		assertThat(saved.get(1).getStageCode()).isEqualTo(TimelineStageCode.CUSTOM);
		assertThat(saved.get(1).getDateText()).isNull();
		assertThat(saved.get(2).getTitle()).isEqualTo("최종 발표");
		assertThat(saved.get(2).getDateType()).isEqualTo(TimelineDateType.TBD);
		assertThat(saved.get(2).getDateText()).isEqualTo("12월 중 예정");
	}

	@Test
	@DisplayName("일정 검증에 실패하면 장학금을 조회·수정하기 전에 막는다")
	void rejectsInvalidTimelineBeforeAnyWrite() {
		ScholarshipManualFullRequest request = withTimeline(List.of(
				new TimelineItemRequest("CUSTOM", null, "SINGLE", LocalDate.of(2026, 11, 20), null, null, null, null)),
				null);

		assertThatThrownBy(() -> store.update(305L, request))
				.isInstanceOf(CustomException.class)
				.extracting("errorCode").isEqualTo(ErrorCode.TIMELINE_TITLE_REQUIRED);
		verify(scholarshipRepository, never()).findById(any());
		verify(scholarshipConditionRepository, never()).deleteByScholarship(any());
		verify(scholarshipTimelineRepository, never()).deleteByScholarship(any());
	}

	@Test
	@DisplayName("수기 등록은 timeline 목록을 함께 저장하고, null 이면 아무 일정도 만들지 않는다")
	void createSavesTimelineOnlyWhenGiven() {
		given(scholarshipRepository.save(any())).willAnswer(invocation -> invocation.getArgument(0));
		given(rawScholarshipRepository.save(any())).willAnswer(invocation -> invocation.getArgument(0));

		store.create(request(LocalDateTime.of(2026, 8, 19, 0, 0), LocalDateTime.of(2026, 9, 4, 23, 59)));
		verify(scholarshipTimelineRepository, never()).save(any());

		store.create(withTimeline(List.of(
				new TimelineItemRequest("DOC_RESULT", "", "SINGLE", LocalDate.of(2026, 10, 1), null, null, null, null)),
				null));
		ArgumentCaptor<ScholarshipTimeline> captor = ArgumentCaptor.forClass(ScholarshipTimeline.class);
		verify(scholarshipTimelineRepository).save(captor.capture());
		assertThat(captor.getValue().getTitle()).isEqualTo("서류 발표");
		verify(scholarshipTimelineRepository, never()).deleteByScholarship(any());
	}

	@Test
	@DisplayName("통합 수정에서 모집 시작·마감이 현재 값과 달라지면 기간을 수기 고정한다")
	void locksPeriodWhenChanged() {
		Scholarship existing = existing(306L);
		ReflectionTestUtils.setField(existing, "applicationStartAt", LocalDateTime.of(2026, 8, 19, 0, 0));
		ReflectionTestUtils.setField(existing, "applicationEndAt", LocalDateTime.of(2026, 9, 4, 0, 0));

		store.update(306L, request(LocalDateTime.of(2026, 8, 19, 0, 0), LocalDateTime.of(2026, 9, 4, 23, 59)));

		assertThat(existing.isPeriodLocked()).isTrue();
	}

	@Test
	@DisplayName("기간이 그대로면(분 단위 비교, 초 이하는 무시) 고정하지 않는다")
	void keepsUnlockedWhenPeriodSame() {
		Scholarship existing = existing(307L);
		ReflectionTestUtils.setField(existing, "applicationStartAt", LocalDateTime.of(2026, 8, 19, 0, 0, 30));
		ReflectionTestUtils.setField(existing, "applicationEndAt", LocalDateTime.of(2026, 9, 4, 23, 59, 59));

		store.update(307L, request(LocalDateTime.of(2026, 8, 19, 0, 0), LocalDateTime.of(2026, 9, 4, 23, 59)));

		assertThat(existing.isPeriodLocked()).isFalse();
	}

	@Test
	@DisplayName("null → 날짜 생김도 기간 변경으로 본다")
	void locksWhenPeriodAdded() {
		Scholarship existing = existing(308L);

		store.update(308L, request(null, LocalDateTime.of(2026, 9, 4, 23, 59)));

		assertThat(existing.isPeriodLocked()).isTrue();
	}

	@Test
	@DisplayName("periodLocked=false 를 명시하면 기간이 바뀌어도 고정을 푼다(자동 수집 값으로 되돌리기)")
	void explicitFalseUnlocks() {
		Scholarship existing = existing(309L);
		existing.changePeriodLocked(true);

		store.update(309L, withTimeline(request(null, LocalDateTime.of(2026, 12, 1, 0, 0)), null, false));

		assertThat(existing.isPeriodLocked()).isFalse();
	}

	@Test
	@DisplayName("periodLocked=true 를 명시하면 기간이 그대로여도 고정한다")
	void explicitTrueLocks() {
		Scholarship existing = existing(310L);
		ReflectionTestUtils.setField(existing, "applicationStartAt", LocalDateTime.of(2026, 8, 19, 0, 0));
		ReflectionTestUtils.setField(existing, "applicationEndAt", LocalDateTime.of(2026, 9, 4, 23, 59));

		store.update(310L, withTimeline(List.of(), true));

		assertThat(existing.isPeriodLocked()).isTrue();
	}

	@Test
	@DisplayName("이미 고정된 장학금은 기간을 안 바꾸고 periodLocked 를 생략해도 고정을 유지한다")
	void keepsExistingLock() {
		Scholarship existing = existing(311L);
		ReflectionTestUtils.setField(existing, "applicationStartAt", LocalDateTime.of(2026, 8, 19, 0, 0));
		ReflectionTestUtils.setField(existing, "applicationEndAt", LocalDateTime.of(2026, 9, 4, 23, 59));
		existing.changePeriodLocked(true);

		store.update(311L, request(LocalDateTime.of(2026, 8, 19, 0, 0), LocalDateTime.of(2026, 9, 4, 23, 59)));

		assertThat(existing.isPeriodLocked()).isTrue();
	}

	@Test
	@DisplayName("수기 등록·원본 수기 정제는 periodLocked 를 보내도 기본값(false)을 유지한다")
	void createIgnoresPeriodLocked() {
		ArgumentCaptor<Scholarship> captor = ArgumentCaptor.forClass(Scholarship.class);
		given(scholarshipRepository.save(captor.capture())).willAnswer(invocation -> invocation.getArgument(0));
		given(rawScholarshipRepository.save(any())).willAnswer(invocation -> invocation.getArgument(0));
		RawScholarship raw = RawScholarship.builder().source("UNIV_KONKUK").sourceId("n-1")
				.parseStatus(ParseStatus.FAILED).build();
		given(rawScholarshipRepository.findById(78L)).willReturn(Optional.of(raw));

		store.create(withTimeline(null, true));
		store.createFromRaw(78L, withTimeline(null, true));

		assertThat(captor.getAllValues()).hasSize(2).noneMatch(Scholarship::isPeriodLocked);
	}

	@Test
	@DisplayName("제목만 고친 저장은 대상 학교·단위·학기·만점·거주 정보·확정 상태를 유지하고 잠그지 않는다")
	void keepsEligibilityWhenOnlyTitleChanges() {
		Scholarship existing = reviewed(401L);
		// 콘솔은 저장된 값을 그대로 다시 보내고, 옛 화면은 새 항목을 아예 보내지 않는다.
		for (boolean oldClient : new boolean[] {false, true}) {
			clearInvocations(scholarshipConditionRepository);
			store.update(401L, edit(List.of(gpa(300, oldClient ? null : GPA_BASIS),
					region("서울 거주 1년 이상", oldClient ? null : RESIDENCE)), null));

			ArgumentCaptor<ScholarshipCondition> saved = ArgumentCaptor.forClass(ScholarshipCondition.class);
			verify(scholarshipConditionRepository, times(2)).save(saved.capture());
			assertThat(saved.getAllValues()).extracting(ConditionCriterionData::of)
					.containsExactly(GPA_BASIS, RESIDENCE);
			assertThat(existing.getTargetSchools()).extracting(School::getName).containsExactly("건국대학교");
			assertThat(existing.getTargetSchoolEvidence()).isEqualTo("건국대학교 재학생");
			assertThat(existing.getEligibilityDataStatus()).isEqualTo(DataStatus.EXTRACTED);
			assertThat(existing.isEligibilityLocked()).isFalse();
		}
	}

	@Test
	@DisplayName("조건을 고치면 잠그고, 검수 완료를 고르지 않으면 확인 필요로 내린다")
	void changedConditionLocksAndNeedsReview() {
		Scholarship existing = reviewed(402L);

		store.update(402L, edit(List.of(gpa(350, GPA_BASIS), region("서울 거주 1년 이상", RESIDENCE)), null));

		assertThat(existing.isEligibilityLocked()).isTrue();
		assertThat(existing.getEligibilityDataStatus()).isEqualTo(DataStatus.REVIEW_REQUIRED);
	}

	@Test
	@DisplayName("옛 화면이 수치를 바꾸면 단위를 추정하지 않고 미검증으로 둔다")
	void oldClientChangingNumberLosesUnit() {
		Scholarship existing = reviewed(403L);

		store.update(403L, edit(List.of(gpa(350, null)), null));

		ArgumentCaptor<ScholarshipCondition> saved = ArgumentCaptor.forClass(ScholarshipCondition.class);
		verify(scholarshipConditionRepository).save(saved.capture());
		assertThat(saved.getValue().getCriterionStatus()).isNull();
		assertThat(saved.getValue().getMetric()).isNull();
		assertThat(existing.getEligibilityDataStatus()).isEqualTo(DataStatus.UNVERIFIED);
	}

	@Test
	@DisplayName("대상 학교를 지정하고 검수를 완료하면 확정하고 잠근다")
	void completesReview() {
		Scholarship existing = existing(404L);
		School second = school(2L, "세종대학교");
		given(schoolRepository.findAllById(any())).willReturn(List.of(KONKUK, second));

		store.update(404L, edit(List.of(gpa(300, GPA_BASIS)), eligibility(TargetSchoolScope.SPECIFIC,
				List.of(1L, 2L), "건국대·세종대 재학생", null, null, true)));

		assertThat(existing.getTargetSchools()).containsExactlyInAnyOrder(KONKUK, second);
		assertThat(existing.getEligibilityDataStatus()).isEqualTo(DataStatus.EXTRACTED);
		assertThat(existing.isEligibilityLocked()).isTrue();
	}

	@Test
	@DisplayName("전국 대상이고 필수 조건이 없으면 제한 없음 근거가 있어야 완료된다")
	void completesNoRestrictionsOnlyWithEvidence() {
		Scholarship existing = existing(405L);
		assertBlocked(405L, List.of(), eligibility(TargetSchoolScope.NATIONWIDE, null, "전국 대학 재학생",
				null, null, true), "근거 문장");

		store.update(405L, edit(List.of(), eligibility(TargetSchoolScope.NATIONWIDE, null, "전국 대학 재학생",
				"성적·소득 제한 없음", null, true)));

		assertThat(existing.getEligibilityDataStatus()).isEqualTo(DataStatus.NO_RESTRICTIONS);
		assertThat(existing.getNoRestrictionsEvidence()).isEqualTo("성적·소득 제한 없음");
	}

	@Test
	@DisplayName("학교 미확인, 일부 대학 근거 없음, 단위 미확인 조건이 있으면 검수를 완료할 수 없다")
	void blocksIncompleteReview() {
		existing(406L);
		assertBlocked(406L, List.of(gpa(300, GPA_BASIS)),
				eligibility(null, null, null, null, null, true), "대상 학교를 지정");
		assertBlocked(406L, List.of(gpa(300, GPA_BASIS)),
				eligibility(TargetSchoolScope.PARTIAL, null, " ", null, null, true), "근거 문장이 필요");
		assertBlocked(406L, List.of(gpa(300, null)),
				eligibility(TargetSchoolScope.PARTIAL, null, "서울 소재 대학", null, null, true), "단위 미확인");
	}

	@Test
	@DisplayName("자동 수집 값으로 되돌리면 잠금을 풀고 미검증으로 두어 다음 수집이 덮게 한다")
	void unlockReturnsToCollectedValues() {
		Scholarship existing = reviewed(407L);
		existing.changeEligibilityLocked(true);

		store.update(407L, edit(List.of(gpa(300, null), region("서울 거주 1년 이상", null)),
				eligibility(null, null, null, null, false, null)));

		assertThat(existing.isEligibilityLocked()).isFalse();
		assertThat(existing.getEligibilityDataStatus()).isEqualTo(DataStatus.UNVERIFIED);
		assertThat(existing.getTargetSchools()).containsExactly(KONKUK);
	}

	@Test
	@DisplayName("자동 판정 불가 표시와 원문은 저장해도 그대로다")
	void keepsUnsupportedCondition() {
		existing(408L);
		ConditionCriterionData unsupported = new ConditionCriterionData(
				CriterionStatus.UNSUPPORTED, null, null, null, null, null, null, null);
		store.update(408L, edit(List.of(new ScholarshipManualFullRequest.Condition(
				ConditionType.RECOMMENDATION_REQUIRED, null, null, null, null, "학교장 추천서", List.of(), List.of(),
				List.of(), unsupported, null)), null));

		ArgumentCaptor<ScholarshipCondition> saved = ArgumentCaptor.forClass(ScholarshipCondition.class);
		verify(scholarshipConditionRepository).save(saved.capture());
		assertThat(saved.getValue().getCriterionStatus()).isEqualTo(CriterionStatus.UNSUPPORTED);
		assertThat(saved.getValue().getConditionType()).isEqualTo(ConditionType.RECOMMENDATION_REQUIRED);
	}

	@Test
	@DisplayName("단위가 유형과 다르거나 만점보다 큰 평점, 지역 없는 거주 조건은 저장하지 않는다")
	void rejectsInvalidCriterion() {
		existing(409L);
		ConditionCriterionData income = new ConditionCriterionData(CriterionStatus.STRUCTURED,
				Metric.INCOME_BRACKET, null, null, null, null, null, null);
		assertInvalidCondition(gpa(300, income), "metric");
		assertInvalidCondition(gpa(480, GPA_BASIS), "gpaScale");
		assertInvalidCondition(new ScholarshipManualFullRequest.Condition(ConditionType.REGION_RESIDENCY,
				ConditionOperator.IN, null, null, null, "거주자", List.of(), List.of(), List.of(), RESIDENCE, null), "status");
	}

	@Test
	@DisplayName("수기 등록은 대상 학교를 모르면 검수 대기, 지정하면 바로 공개로 시작한다")
	void manualCreateIsHeldWithoutTargetSchool() {
		ArgumentCaptor<Scholarship> captor = ArgumentCaptor.forClass(Scholarship.class);
		given(scholarshipRepository.save(captor.capture())).willAnswer(invocation -> invocation.getArgument(0));
		given(rawScholarshipRepository.save(any())).willAnswer(invocation -> invocation.getArgument(0));
		given(schoolRepository.findAllById(any())).willReturn(List.of(KONKUK));

		store.create(edit(List.of(), null));
		store.create(edit(List.of(), eligibility(TargetSchoolScope.SPECIFIC, List.of(1L), "건국대", null, null, null)));

		assertThat(captor.getAllValues()).extracting(Scholarship::isReviewHeld).containsExactly(true, false);
	}

	@Test
	@DisplayName("감사 기록 복구: 새 기록은 학교·단위·상태·잠금을 모두 되살린다")
	void restoresRecordedEligibility() {
		Scholarship existing = reviewed(410L);
		TargetSchoolData school = TargetSchoolData.of(existing);
		List<ConditionData> recorded = List.of(recordedGpa(GPA_BASIS));
		existing.resetEligibility(DataStatus.UNVERIFIED);
		given(schoolRepository.findAllById(any())).willReturn(List.of(KONKUK));

		store.replaceConditionsFromSnapshot(410L, recorded);
		ArgumentCaptor<ScholarshipCondition> saved = ArgumentCaptor.forClass(ScholarshipCondition.class);
		verify(scholarshipConditionRepository).save(saved.capture());
		given(scholarshipConditionRepository.findAllByScholarshipId(410L)).willReturn(saved.getAllValues());
		store.restoreEligibilityFromSnapshot(410L, school,
				new EligibilityStatusData(DataStatus.EXTRACTED, null), true);

		assertThat(ConditionCriterionData.of(saved.getValue())).isEqualTo(GPA_BASIS);
		assertThat(existing.getTargetSchools()).containsExactly(KONKUK);
		assertThat(existing.getTargetSchoolEvidence()).isEqualTo("건국대학교 재학생");
		assertThat(existing.getEligibilityDataStatus()).isEqualTo(DataStatus.EXTRACTED);
		assertThat(existing.isEligibilityLocked()).isTrue();
	}

	@Test
	@DisplayName("감사 기록 복구: 단위가 없던 옛 기록은 내용이 같은 조건만 단위를 이어받고 학교는 유지한다")
	void restoresOldRecordWithoutLosingCurrentUnits() {
		Scholarship existing = reviewed(411L);
		ConditionData other = new ConditionData(1L, "ACADEMIC_CRITERIA", "GTE", "REQUIRED", 80, null,
				"백분위 80 이상", true, List.of(), null, null);

		store.replaceConditionsFromSnapshot(411L, List.of(recordedGpa(null), other));

		ArgumentCaptor<ScholarshipCondition> saved = ArgumentCaptor.forClass(ScholarshipCondition.class);
		verify(scholarshipConditionRepository, times(2)).save(saved.capture());
		assertThat(saved.getAllValues()).extracting(ConditionCriterionData::of)
				.containsExactly(GPA_BASIS, ConditionCriterionData.UNKNOWN);
		assertThat(existing.getTargetSchools()).containsExactly(KONKUK);
		assertThat(existing.getEligibilityDataStatus()).isEqualTo(DataStatus.UNVERIFIED);
	}

	// --- 통합 공고의 전형 ---

	private static final ConditionRouteData ROUTE_A = ConditionRouteData.route(1, "가온장학");
	private static final ConditionRouteData ROUTE_B = ConditionRouteData.route(2, "누리장학");

	/** 평점은 가온장학, 거주는 누리장학 조건으로 나뉜 통합 공고. 검수 전이다. */
	private Scholarship combined(Long id) {
		Scholarship value = reviewed(id);
		value.changeEligibilityDataStatus(DataStatus.REVIEW_REQUIRED, null);
		ReflectionTestUtils.setField(value, "combined", true);
		List<ScholarshipCondition> rows = scholarshipConditionRepository.findAllByScholarshipId(id);
		rows.get(0).applyRoute(ConditionScope.ROUTE, 1, "가온장학");
		rows.get(1).applyRoute(ConditionScope.ROUTE, 2, "누리장학");
		return value;
	}

	private static ScholarshipManualFullRequest.Condition on(ConditionRouteData route,
			ScholarshipManualFullRequest.Condition c) {
		return new ScholarshipManualFullRequest.Condition(c.conditionType(), c.operator(), c.necessity(), c.valueInt(),
				c.valueIntMax(), c.valueString(), c.refLabels(), c.refIds(), c.refCodes(), c.criterion(), route);
	}

	private ScholarshipManualFullRequest combinedEdit(ScholarshipManualFullRequest.Eligibility eligibility,
			ScholarshipManualFullRequest.Condition... conditions) {
		ScholarshipManualFullRequest b = edit(List.of(conditions), eligibility);
		return new ScholarshipManualFullRequest(b.title(), b.provider(), b.summary(), b.description(),
				b.scholarshipType(), null, null, b.recruitmentStatus(), null, null, b.homepageUrl(), b.detailUrl(),
				null, true, null, null, null, null, null, null, null, null, b.source(), b.conditions(), List.of(), null,
				null, null, eligibility);
	}

	private List<ScholarshipCondition> savedConditions(int count) {
		ArgumentCaptor<ScholarshipCondition> saved = ArgumentCaptor.forClass(ScholarshipCondition.class);
		verify(scholarshipConditionRepository, times(count)).save(saved.capture());
		return saved.getAllValues();
	}

	private static final ScholarshipManualFullRequest.Eligibility COMPLETE =
			eligibility(null, null, null, null, null, true);

	@Test
	@DisplayName("모든 조건의 전형을 정하면 통합 공고도 검수를 완료하고 잠근다")
	void completesCombinedNotice() {
		Scholarship existing = combined(420L);

		store.update(420L, combinedEdit(COMPLETE, on(ROUTE_A, gpa(300, GPA_BASIS)),
				on(ROUTE_B, region("서울 거주 1년 이상", RESIDENCE))));

		assertThat(savedConditions(2)).extracting(ConditionRouteData::of).containsExactly(ROUTE_A, ROUTE_B);
		assertThat(existing.getEligibilityDataStatus()).isEqualTo(DataStatus.EXTRACTED);
		assertThat(existing.isEligibilityLocked()).isTrue();
	}

	@Test
	@DisplayName("전형 미확인 조건, 하나뿐인 전형, 필수 조건이 없는 전형이 있으면 통합 공고 검수를 완료할 수 없다")
	void blocksIncompleteCombinedNotice() {
		combined(421L);
		ScholarshipManualFullRequest.Condition a = on(ROUTE_A, gpa(300, GPA_BASIS));
		ScholarshipManualFullRequest.Condition region = region("서울 거주 1년 이상", RESIDENCE);
		ScholarshipManualFullRequest.Condition preferred = new ScholarshipManualFullRequest.Condition(
				region.conditionType(), region.operator(), ConditionNecessity.PREFERRED, null, null,
				region.valueString(), region.refLabels(), region.refIds(), region.refCodes(), region.criterion(), ROUTE_B);

		assertCombinedBlocked("전형 미확인", a, on(ConditionRouteData.UNKNOWN, region));
		assertCombinedBlocked("두 개 이상", a, on(ConditionRouteData.COMMON, region));
		assertCombinedBlocked("전형 2(누리장학)", a, preferred);
	}

	private void assertCombinedBlocked(String reason, ScholarshipManualFullRequest.Condition... conditions) {
		assertThatThrownBy(() -> store.update(421L, combinedEdit(COMPLETE, conditions)))
				.isInstanceOfSatisfying(CustomDetailException.class, e -> assertThat(
						((EligibilityReviewBlockedResponse) e.getDetail()).reasons())
						.anyMatch(text -> text.contains(reason)));
	}

	@Test
	@DisplayName("번호나 이름이 빠진 전형, 공통 조건의 전형 이름, 같은 번호의 다른 이름은 저장하지 않는다")
	void rejectsInvalidRoute() {
		assertInvalidRoute("routeNumber", new ConditionRouteData(ConditionScope.ROUTE, 0, "가온장학"));
		assertInvalidRoute("routeName", new ConditionRouteData(ConditionScope.ROUTE, 1, " "));
		assertInvalidRoute("routeScope", new ConditionRouteData(ConditionScope.COMMON, 1, null));
		assertInvalidRoute("routeName", ConditionRouteData.route(2, "다른 이름"));
	}

	private void assertInvalidRoute(String field, ConditionRouteData route) {
		combined(422L);
		assertThatThrownBy(() -> store.update(422L, combinedEdit(null,
				on(ROUTE_B, region("서울 거주 1년 이상", RESIDENCE)), on(route, gpa(300, GPA_BASIS)))))
				.isInstanceOfSatisfying(CustomDetailException.class, e -> assertThat(
						((ConditionFieldErrorResponse) e.getDetail()).field()).isEqualTo(field));
	}

	@Test
	@DisplayName("전형을 모르는 요청은 내용이 같은 조건의 전형을 이어받고, 전형만 바꿔도 다시 확인받는다")
	void inheritsOrChangesRoute() {
		Scholarship existing = combined(423L);
		existing.changeEligibilityDataStatus(DataStatus.EXTRACTED, null);

		store.update(423L, combinedEdit(null, gpa(300, null), region("서울 거주 1년 이상", RESIDENCE)));
		assertThat(savedConditions(2)).extracting(ConditionRouteData::of).containsExactly(ROUTE_A, ROUTE_B);
		assertThat(existing.getEligibilityDataStatus()).isEqualTo(DataStatus.EXTRACTED);
		assertThat(existing.isEligibilityLocked()).isFalse();

		clearInvocations(scholarshipConditionRepository);
		store.update(423L, combinedEdit(null, on(ROUTE_B, gpa(300, null)),
				on(ROUTE_A, region("서울 거주 1년 이상", RESIDENCE))));
		assertThat(savedConditions(2)).extracting(ConditionCriterionData::of).containsExactly(GPA_BASIS, RESIDENCE);
		assertThat(existing.getEligibilityDataStatus()).isEqualTo(DataStatus.REVIEW_REQUIRED);
		assertThat(existing.isEligibilityLocked()).isTrue();
	}

	@Test
	@DisplayName("감사 기록 복구: 전형을 되살리고, 전형이 없던 옛 기록은 내용이 같은 조건의 전형을 이어받는다")
	void restoresRoutes() {
		combined(424L);
		ConditionData old = recordedGpa(GPA_BASIS);
		ConditionData recorded = new ConditionData(old.id(), old.conditionType(), old.operator(), old.necessity(),
				old.valueInt(), old.valueIntMax(), old.valueString(), true, List.of(), GPA_BASIS, ROUTE_B);

		store.replaceConditionsFromSnapshot(424L, List.of(recorded));
		assertThat(savedConditions(1)).extracting(ConditionRouteData::of).containsExactly(ROUTE_B);

		clearInvocations(scholarshipConditionRepository);
		store.replaceConditionsFromSnapshot(424L, List.of(old));
		assertThat(savedConditions(1)).extracting(ConditionRouteData::of).containsExactly(ROUTE_A);
	}

	private static ConditionData recordedGpa(ConditionCriterionData criterion) {
		return new ConditionData(1L, "ACADEMIC_CRITERIA", "GTE", "REQUIRED", 300, null,
				"직전 학기 평점 3.0 이상", true, List.of(), criterion, null);
	}

	private static final School KONKUK = school(1L, "건국대학교");
	private static final ConditionCriterionData GPA_BASIS = new ConditionCriterionData(CriterionStatus.STRUCTURED,
			Metric.GPA, AcademicPeriod.PREVIOUS_SEMESTER, new BigDecimal("4.50"), null, null, null, null);
	private static final ConditionCriterionData RESIDENCE = new ConditionCriterionData(CriterionStatus.STRUCTURED,
			null, null, null, ResidenceSubject.GUARDIAN, ResidenceBasis.REGISTERED_ADDRESS, 12, null);

	private static School school(Long id, String name) {
		School school = School.builder().name(name).build();
		ReflectionTestUtils.setField(school, "id", id);
		return school;
	}

	/** 평점 3.0 이상, 보호자 서울 1년 거주 조건으로 확정된 건국대 공고. */
	private Scholarship reviewed(Long id) {
		Scholarship value = existing(id);
		value.changeTargetSchools(TargetSchoolScope.SPECIFIC, List.of(KONKUK), "건국대학교 재학생");
		value.changeEligibilityDataStatus(DataStatus.EXTRACTED, null);
		ScholarshipCondition gpa = ScholarshipCondition.builder().scholarship(value)
				.conditionType(ConditionType.ACADEMIC_CRITERIA).operator(ConditionOperator.GTE).valueInt(300)
				.valueString("직전 학기 평점 3.0 이상").build();
		gpa.applyNumeric(CriterionStatus.STRUCTURED, Metric.GPA, ConditionOperator.GTE, 300, null,
				AcademicPeriod.PREVIOUS_SEMESTER, new BigDecimal("4.50"));
		ScholarshipCondition region = ScholarshipCondition.builder().scholarship(value)
				.conditionType(ConditionType.REGION_RESIDENCY).operator(ConditionOperator.IN)
				.valueString("서울 거주 1년 이상").build();
		region.applyRefs(Set.of(ConditionRef.ofId(17L)));
		region.applyResidence(CriterionStatus.STRUCTURED, ResidenceSubject.GUARDIAN,
				ResidenceBasis.REGISTERED_ADDRESS, 12, null);
		given(scholarshipConditionRepository.findAllByScholarshipId(id)).willReturn(List.of(gpa, region));
		return value;
	}

	private static ScholarshipManualFullRequest.Condition gpa(int value, ConditionCriterionData criterion) {
		return new ScholarshipManualFullRequest.Condition(ConditionType.ACADEMIC_CRITERIA, ConditionOperator.GTE,
				ConditionNecessity.REQUIRED, value, null, "직전 학기 평점 3.0 이상", List.of(), List.of(), List.of(),
				criterion, null);
	}

	private static ScholarshipManualFullRequest.Condition region(String text, ConditionCriterionData criterion) {
		return new ScholarshipManualFullRequest.Condition(ConditionType.REGION_RESIDENCY, ConditionOperator.IN,
				ConditionNecessity.REQUIRED, null, null, text, List.of(), List.of(17L), List.of(), criterion, null);
	}

	private static ScholarshipManualFullRequest.Eligibility eligibility(TargetSchoolScope scope, List<Long> ids,
			String evidence, String noRestrictions, Boolean locked, Boolean completed) {
		return new ScholarshipManualFullRequest.Eligibility(scope, ids, evidence, noRestrictions, locked, completed);
	}

	private void assertBlocked(Long id, List<ScholarshipManualFullRequest.Condition> conditions,
			ScholarshipManualFullRequest.Eligibility eligibility, String reason) {
		assertThatThrownBy(() -> store.update(id, edit(conditions, eligibility)))
				.isInstanceOfSatisfying(CustomDetailException.class, e -> {
					assertThat(e.getErrorCode()).isEqualTo(ErrorCode.ELIGIBILITY_REVIEW_BLOCKED);
					assertThat(((EligibilityReviewBlockedResponse) e.getDetail()).reasons())
							.anyMatch(text -> text.contains(reason));
				});
	}

	private void assertInvalidCondition(ScholarshipManualFullRequest.Condition condition, String field) {
		assertThatThrownBy(() -> store.update(409L, edit(List.of(condition), null)))
				.isInstanceOfSatisfying(CustomDetailException.class, e -> assertThat(
						((ConditionFieldErrorResponse) e.getDetail()).field()).isEqualTo(field));
	}

	private ScholarshipManualFullRequest edit(List<ScholarshipManualFullRequest.Condition> conditions,
			ScholarshipManualFullRequest.Eligibility eligibility) {
		ScholarshipManualFullRequest b = request(null, null);
		return new ScholarshipManualFullRequest("고친 제목", b.provider(), b.summary(), b.description(),
				b.scholarshipType(), null, null, b.recruitmentStatus(), null, null, b.homepageUrl(), b.detailUrl(),
				null, false, null, null, null, null, null, null, null, null, b.source(), conditions, List.of(), null,
				null, null, eligibility);
	}

	private Scholarship existing(Long id) {
		Scholarship existing = Scholarship.builder()
				.title("수정 전")
				.scholarshipType(ScholarshipType.EXTERNAL)
				.recruitmentStatus(RecruitmentStatus.OPEN)
				.build();
		ReflectionTestUtils.setField(existing, "id", id);
		org.mockito.Mockito.lenient().when(scholarshipRepository.findById(id)).thenReturn(Optional.of(existing));
		return existing;
	}

	static ScholarshipManualFullRequest withTimeline(ScholarshipManualFullRequest b,
			List<TimelineItemRequest> timeline, Boolean periodLocked) {
		return new ScholarshipManualFullRequest(b.title(), b.provider(), b.summary(), b.description(),
				b.scholarshipType(), b.applicationStartAt(), b.applicationEndAt(), b.recruitmentStatus(),
				b.selectionCount(), b.amount(), b.homepageUrl(), b.detailUrl(), b.noticeKind(), b.combined(),
				b.submissionMethod(), b.submissionChannel(), b.submissionEvidence(), b.contact(),
				b.essayRequirement(), b.essayEvidence(), b.interviewRequirement(), b.interviewEvidence(),
				b.source(), b.conditions(), b.documents(), b.imageSourceUrl(), timeline, periodLocked);
	}

	private ScholarshipManualFullRequest withTimeline(List<TimelineItemRequest> timeline, Boolean periodLocked) {
		return withTimeline(request(LocalDateTime.of(2026, 8, 19, 0, 0), LocalDateTime.of(2026, 9, 4, 23, 59)),
				timeline, periodLocked);
	}

	private ScholarshipManualFullRequest request(LocalDateTime start, LocalDateTime end) {
		return new ScholarshipManualFullRequest(
				"건국희망 장학", "건국대학교", "저소득층 등록금 지원", "상세 설명",
				ScholarshipType.INTERNAL, start, end, RecruitmentStatus.OPEN, null, null,
				"https://www.konkuk.ac.kr", "https://www.konkuk.ac.kr/detail", null, false,
				"온라인 신청", SubmissionChannel.ONLINE, "포털에서 신청", "02-450-0000",
				RequirementLevel.REQUIRED, "자기소개서 제출", RequirementLevel.NOT_REQUIRED, "면접 없음",
				new ScholarshipManualFullRequest.Source("https://www.konkuk.ac.kr/detail", "<p>원문</p>"),
				List.of(new ScholarshipManualFullRequest.Condition(
						ConditionType.REGION_RESIDENCY, ConditionOperator.IN, ConditionNecessity.REQUIRED,
						null, null, "서울특별시 거주자", List.of("서울 광진구"))),
				List.of(new ScholarshipManualFullRequest.Document("신청서", false, 0,
						"https://example.com/form.pdf")),
				"https://example.com/poster.jpg");
	}
}
