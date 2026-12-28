package com.wishconnect.domain.scholarship.dto;

import com.wishconnect.domain.scholarship.entity.ConditionNecessity;
import com.wishconnect.domain.scholarship.entity.ConditionOperator;
import com.wishconnect.domain.scholarship.entity.ConditionType;
import com.wishconnect.domain.scholarship.entity.NoticeKind;
import com.wishconnect.domain.scholarship.entity.RecruitmentStatus;
import com.wishconnect.domain.scholarship.entity.RequirementLevel;
import com.wishconnect.domain.scholarship.entity.ScholarshipType;
import com.wishconnect.domain.scholarship.entity.SubmissionChannel;
import com.wishconnect.domain.scholarship.entity.TargetSchoolScope;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.time.LocalDateTime;
import java.util.List;

@Schema(description = "장학금·원문·조건·서류·선발 일정·이미지를 함께 저장하는 관리자 수기 등록 요청")
public record ScholarshipManualFullRequest(
		@NotBlank @Size(max = 500) String title,
		@Size(max = 200) String provider,
		String summary,
		String description,
		ScholarshipType scholarshipType,
		LocalDateTime applicationStartAt,
		LocalDateTime applicationEndAt,
		RecruitmentStatus recruitmentStatus,
		@PositiveOrZero Integer selectionCount,
		@PositiveOrZero Long amount,
		@Size(max = 1000) String homepageUrl,
		@Size(max = 1000) String detailUrl,
		NoticeKind noticeKind,
		boolean combined,
		@Size(max = 300) String submissionMethod,
		SubmissionChannel submissionChannel,
		String submissionEvidence,
		@Size(max = 500) String contact,
		RequirementLevel essayRequirement,
		String essayEvidence,
		RequirementLevel interviewRequirement,
		String interviewEvidence,
		@Valid Source source,
		@Valid List<Condition> conditions,
		@Valid List<Document> documents,
		@Size(max = 1000) String imageSourceUrl,
		@Schema(description = """
				선발 일정. 조건·서류와 의미가 다르다.
				null 또는 생략: 기존 일정 유지 / []: 모두 삭제 / 목록: 그 목록으로 전체 교체(순서는 배열 순서, 출처 MANUAL).
				최대 10행. 검증 실패는 TIMELINE_* 오류와 data(index·field·maxLength)로 돌려준다.""")
		List<TimelineItemRequest> timeline,
		@Schema(description = """
				모집기간 수기 고정(통합 수정에서만 쓴다). 생략하면 모집 시작·마감이 현재 값과 달라질 때 자동으로 true.
				명시하면 그 값을 우선한다 — false 는 "자동 수집 값으로 되돌리기"(다음 동기화·재파싱부터 수집 기간으로 덮임).
				수기 등록·원본 수기 정제에서는 무시한다.""")
		Boolean periodLocked,
		@Schema(description = "대상 학교와 검수 상태. 생략하면 저장된 대상 학교를 유지한다")
		@Valid Eligibility eligibility
) {

	@Schema(description = "대상 학교·자격 잠금·검수 완료")
	public record Eligibility(
			@Schema(description = "생략하면 저장된 범위·학교·근거를 모두 유지한다")
			TargetSchoolScope targetSchoolScope,
			@Schema(description = "SPECIFIC 일 때 학교 ID 목록") List<Long> targetSchoolIds,
			@Schema(description = "범위를 정한 원문 문장. 일부 대학·전국 대학은 검수 완료에 필요하다")
			@Size(max = 2000) String targetSchoolEvidence,
			@Schema(description = "자격 제한이 없다고 적힌 원문 문장. 전국 대상이고 필수 조건이 없을 때 필요하다")
			@Size(max = 2000) String noRestrictionsEvidence,
			@Schema(description = """
					자격 정보 잠금. 생략하면 대상 학교나 조건이 바뀔 때 자동으로 켠다.
					false 는 "자동 수집 값으로 되돌리기"다. 지금 값은 남고 다음 동기화·재파싱이 덮는다.""")
			Boolean locked,
			@Schema(description = "원문을 확인해 자격 정보를 확정한다. 요건이 부족하면 ELIGIBILITY_REVIEW_BLOCKED")
			Boolean reviewCompleted
	) {
	}

	/** 대상 학교를 모르는 경로용. 저장된 대상 학교를 유지한다. */
	public ScholarshipManualFullRequest(String title, String provider, String summary, String description,
			ScholarshipType scholarshipType, LocalDateTime applicationStartAt, LocalDateTime applicationEndAt,
			RecruitmentStatus recruitmentStatus, Integer selectionCount, Long amount, String homepageUrl,
			String detailUrl, NoticeKind noticeKind, boolean combined, String submissionMethod,
			SubmissionChannel submissionChannel, String submissionEvidence, String contact,
			RequirementLevel essayRequirement, String essayEvidence, RequirementLevel interviewRequirement,
			String interviewEvidence, Source source, List<Condition> conditions, List<Document> documents,
			String imageSourceUrl, List<TimelineItemRequest> timeline, Boolean periodLocked) {
		this(title, provider, summary, description, scholarshipType, applicationStartAt, applicationEndAt,
				recruitmentStatus, selectionCount, amount, homepageUrl, detailUrl, noticeKind, combined,
				submissionMethod, submissionChannel, submissionEvidence, contact, essayRequirement, essayEvidence,
				interviewRequirement, interviewEvidence, source, conditions, documents, imageSourceUrl, timeline,
				periodLocked, null);
	}

	/** 선발 일정·기간 고정을 모르는 경로(엑셀 일괄 등록 등)용. timeline=null 이라 기존 일정을 건드리지 않는다. */
	public ScholarshipManualFullRequest(String title, String provider, String summary, String description,
			ScholarshipType scholarshipType, LocalDateTime applicationStartAt, LocalDateTime applicationEndAt,
			RecruitmentStatus recruitmentStatus, Integer selectionCount, Long amount, String homepageUrl,
			String detailUrl, NoticeKind noticeKind, boolean combined, String submissionMethod,
			SubmissionChannel submissionChannel, String submissionEvidence, String contact,
			RequirementLevel essayRequirement, String essayEvidence, RequirementLevel interviewRequirement,
			String interviewEvidence, Source source, List<Condition> conditions, List<Document> documents,
			String imageSourceUrl) {
		this(title, provider, summary, description, scholarshipType, applicationStartAt, applicationEndAt,
				recruitmentStatus, selectionCount, amount, homepageUrl, detailUrl, noticeKind, combined,
				submissionMethod, submissionChannel, submissionEvidence, contact, essayRequirement, essayEvidence,
				interviewRequirement, interviewEvidence, source, conditions, documents, imageSourceUrl, null, null);
	}

	@Schema(description = "수기 등록 근거 원문. 입력 전체는 rawJson에도 자동 보관됩니다.")
	public record Source(
			@Size(max = 1000) String sourceUrl,
			String rawHtml
	) {
	}

	@Schema(description = "지원 자격 또는 우대 조건")
	public record Condition(
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) @NotNull ConditionType conditionType,
			ConditionOperator operator,
			ConditionNecessity necessity,
			Integer valueInt,
			Integer valueIntMax,
			@NotBlank String valueString,
			@Schema(description = "지역·전공·가정형태 등 화면에서 선택한 마스터 라벨") List<String> refLabels,
			@Schema(description = "통합 수정 시 기존 숫자 참조 보존용") List<Long> refIds,
			@Schema(description = "통합 수정 시 기존 enum 코드 참조 보존용") List<String> refCodes,
			@Schema(description = "단위와 비교 기준. 생략하면 내용이 같은 기존 조건의 값을 이어받고, 없으면 단위 미확인")
			@Valid ConditionCriterionData criterion,
			@Schema(description = "통합 공고에서 걸리는 전형. 생략하면 내용이 같은 기존 조건의 값을 이어받고, 없으면 전형 미확인")
			ConditionRouteData route
	) {
		public Condition(ConditionType conditionType, ConditionOperator operator,
				ConditionNecessity necessity, Integer valueInt, Integer valueIntMax,
				String valueString, List<String> refLabels) {
			this(conditionType, operator, necessity, valueInt, valueIntMax,
					valueString, refLabels, List.of(), List.of(), null, null);
		}
	}

	@Schema(description = "제출 서류")
	public record Document(
			@NotBlank @Size(max = 200) String name,
			boolean essay,
			@PositiveOrZero Integer displayOrder,
			@Size(max = 1000) String downloadUrl
	) {
	}
}
