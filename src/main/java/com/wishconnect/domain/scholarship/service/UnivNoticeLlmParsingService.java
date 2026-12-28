package com.wishconnect.domain.scholarship.service;

import com.wishconnect.domain.application.client.LlmClient;
import com.wishconnect.domain.scholarship.dto.NoticeParsingResponse;
import com.wishconnect.domain.common.service.ImageStorageService;
import com.wishconnect.domain.scholarship.dto.ParsedNotice;
import com.wishconnect.domain.scholarship.dto.TemporalParseResult;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.DataStatus;
import com.wishconnect.domain.scholarship.entity.ConditionNecessity;
import com.wishconnect.domain.scholarship.entity.ConditionType;
import com.wishconnect.domain.scholarship.entity.TargetSchoolScope;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.wishconnect.domain.application.config.LlmProperties;
import com.wishconnect.domain.scholarship.entity.NoticeParseLog;
import com.wishconnect.domain.scholarship.entity.NoticeKind;
import com.wishconnect.domain.scholarship.entity.ParseStatus;
import com.wishconnect.domain.scholarship.repository.NoticeParseLogRepository;
import com.wishconnect.domain.application.client.LlmFailureClassifier;
import com.wishconnect.global.exception.CustomException;
import com.wishconnect.global.operation.AdminJobFailureType;
import com.wishconnect.global.exception.ErrorCode;
import com.wishconnect.domain.scholarship.entity.RawScholarship;
import com.wishconnect.domain.scholarship.entity.RecruitmentStatus;
import com.wishconnect.domain.scholarship.entity.Scholarship;
import com.wishconnect.domain.scholarship.entity.ScholarshipCondition;
import com.wishconnect.domain.scholarship.entity.ScholarshipDocument;
import com.wishconnect.domain.scholarship.entity.ScholarshipType;
import com.wishconnect.domain.scholarship.repository.RawScholarshipRepository;
import com.wishconnect.domain.scholarship.repository.ScholarshipConditionRepository;
import com.wishconnect.domain.scholarship.repository.ScholarshipDocumentRepository;
import com.wishconnect.domain.scholarship.repository.ScholarshipRepository;
import com.wishconnect.domain.scholarship.util.ConditionCriterionParser;
import com.wishconnect.domain.scholarship.util.KosafNoticeText;
import com.wishconnect.domain.scholarship.util.PostingSchools;
import com.wishconnect.domain.scholarship.util.NoticeTimelineParser;
import com.wishconnect.domain.scholarship.util.NoticeHtmlExtractor;
import com.wishconnect.domain.scholarship.util.ScholarshipDedupKey;
import com.wishconnect.domain.scholarship.util.TemporalCandidateParser;
import com.wishconnect.domain.scholarship.util.UnivNoticeLlmParser;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.Set;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/*
대학 장학공지(UNIV_*)의 raw_html 을 LLM 으로 파싱해 scholarship 으로 정제하는 서비스입니다.

공공데이터 포털(KOSAF 등)은 응답이 이미 구조화돼 있어 LLM 이 필요 없습니다. 기존
ScholarshipSyncService 가 그대로 처리하고, 이 서비스는 source 가 UNIV_ 로 시작하는 것만 봅니다.

두 가지 모드가 있습니다.
- 신규 파싱: parse_status = PENDING 인 것만
- 재파싱   : 상태와 무관하게 전체. 정규식으로 잘못 파싱된 기존 데이터를 덮어씁니다.

dryRun 을 켜면 DB 에 쓰지 않고 결과만 돌려줍니다. 정규식 결과와 LLM 결과를 사람이 비교해
전환 여부를 판단하는 단계에 쓰기 위한 것입니다(LLM 자기채점은 순환이라 쓰지 않습니다).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class UnivNoticeLlmParsingService {

	/** 대학 크롤링 출처의 공통 접두사. 공공데이터와 구분하는 기준이다. */
	private static final String UNIV_SOURCE_PREFIX = "UNIV_";

	/**
	 * 한 번에 처리할 최대 건수.
	 * 첫 실행에서 수천 건을 한 번에 돌리면 크레딧이 순식간에 소진되므로 상한을 둔다.
	 */
	private static final int MAX_BATCH_SIZE = 100;
	private static final int DEFAULT_BATCH_SIZE = 20;

	/** description 컬럼에 남길 본문 길이. 상세 화면 노출용이라 전문이 필요하지 않다. */
	private static final int MAX_DESCRIPTION_CHARS = 2_000;

	private static final Pattern ESSAY_DOCUMENT = Pattern.compile(
			"(자기\\s*소개서|자소서|학업\\s*계획서|수학\\s*계획서|전인적\\s*성장\\s*계획서|에세이|essay)",
			Pattern.CASE_INSENSITIVE);
	private static final int MAX_DOCUMENTS = 12;

	private static final Set<ConditionType> REF_TYPES = EnumSet.of(ConditionType.REGION_RESIDENCY,
			ConditionType.MAJOR_FIELD, ConditionType.SPECIFIC_QUALIFICATION, ConditionType.RESTRICTION,
			ConditionType.FINANCIAL_AID_TYPE);
	/** 자격이 첨부에만 있다는 안내. 모델은 첨부 내용을 보지 못한다. */
	private static final Pattern ELIGIBILITY_IN_ATTACHMENT = Pattern.compile(
			"(?:자격|대상)[^\\n.]{0,20}(?:첨부|붙임|별첨)|(?:첨부|붙임|별첨)[^\\n.]{0,15}(?:자격|대상)");
	private static final Pattern SEE_HOMEPAGE = Pattern.compile("홈페이지[^,]{0,10}(?:참고|참조|확인)|기관 ?확인 ?필요");
	private static final Pattern NO_RESTRICTIONS = Pattern.compile(
			"(?:자격|대상|조건)[^.\\n]{0,8}(?:제한 ?(?:이|은)? ?없|무관)|누구나");

	/** 본문을 못 뽑아 LLM 을 부르지 않은 경우의 이력용 자리표시. */
	private static final UnivNoticeLlmParser.ExtractedBody EMPTY_BODY =
			new UnivNoticeLlmParser.ExtractedBody("", false, 0);

	private final RawScholarshipRepository rawScholarshipRepository;
	// 포스터는 수집기가 아니라 여기서 붙인다 — 수집 시점에는 아직 scholarship 이 없다.
	private final ImageStorageService imageStorageService;
	private final ScholarshipRepository scholarshipRepository;
	private final ScholarshipConditionRepository scholarshipConditionRepository;
	private final ScholarshipDocumentRepository scholarshipDocumentRepository;
	private final UnivNoticeLlmParser parser;
	// 교내 공고를 다른 학교 학생에게 보여주지 않으려면 어느 학교 것인지 구조로 남겨야 한다.
	private final com.wishconnect.domain.common.service.SchoolResolver schoolResolver;
	private final LlmClient llmClient;
	// 파싱 1회를 기록해 정확도 측정·실패 원인 추적에 쓴다.
	private final NoticeParseLogRepository noticeParseLogRepository;
	private final LlmProperties llmProperties;
	private final ObjectMapper objectMapper;
	private final ConditionRefResolver conditionRefResolver;
	private final CrawledScholarshipTimelineService timelineService;
	private final TemporalCandidateParser temporalParser;

	/**
	 * 대학 장학공지를 LLM 으로 파싱한다.
	 *
	 * @param limit   처리 건수 (1 ~ {@value #MAX_BATCH_SIZE})
	 * @param reparse true 면 이미 파싱된 것까지 다시 파싱해 덮어쓴다
	 * @param dryRun  true 면 DB 에 쓰지 않고 결과만 반환한다
	 */
	@Transactional
	public NoticeParsingResponse parse(int limit, boolean reparse, boolean dryRun) {
		return parse(limit, reparse, dryRun, List.of());
	}

	/**
	 * @param rawIds 비어 있지 않으면 <b>이 공지들만</b> 처리한다. 프롬프트 버전 필터를 건너뛴다.
	 *               추출기를 고쳐 같은 공지의 결과가 달라질 때 쓴다.
	 */
	@Transactional
	public NoticeParsingResponse parse(int limit, boolean reparse, boolean dryRun, List<Long> rawIds) {
		return parse(limit, reparse, dryRun, rawIds, true);
	}

	/**
	 * @param skipComplete 이미 제목·마감일이 제대로 들어간 공고를 건너뛴다(기본). 결과가 좋아질
	 *                     여지가 없는 건에 크레딧을 쓰지 않기 위해서다. 프롬프트를 크게 바꿔
	 *                     전부 다시 보고 싶을 때만 false 로 둔다.
	 */
	@Transactional
	public NoticeParsingResponse parse(int limit, boolean reparse, boolean dryRun, List<Long> rawIds,
			boolean skipComplete) {
		int size = Math.min(Math.max(limit, 1), MAX_BATCH_SIZE);
		var page = PageRequest.of(0, size);
		if (rawIds != null && !rawIds.isEmpty()) {
			List<RawScholarship> picked = rawScholarshipRepository.findByIdInOrderByIdAsc(
					rawIds.stream().distinct().limit(size).toList());
			return run(picked, reparse, dryRun);
		}
		List<RawScholarship> targets = reparse
				? (skipComplete
						? rawScholarshipRepository.findIncompleteReparseTargets(
								UNIV_SOURCE_PREFIX, UnivNoticeLlmParser.PROMPT_VERSION, page)
						: rawScholarshipRepository.findReparseTargets(
								UNIV_SOURCE_PREFIX, UnivNoticeLlmParser.PROMPT_VERSION, page))
				: rawScholarshipRepository.findBySourceStartingWithAndParseStatusAndDismissedAtIsNullOrderByIdAsc(
						UNIV_SOURCE_PREFIX, ParseStatus.PENDING, page);
		return run(targets, reparse, dryRun);
	}

	/**
	 * 공공데이터(KOSAF) 장학금의 <b>조건·서류만</b> 채운다.
	 *
	 * <p>제목·기간·금액은 이미 정확한 구조화 필드로 들어와 있다. 그런데 자격 요건은 전부
	 * 자유 텍스트라 추천 대조에 쓸 수가 없었다 — "경기도에 주민등록상 2025.04.01 이전부터
	 * 계속 거주하는 도민" 이 통짜 문자열로만 있었다.
	 *
	 * <p>대학 공지와 같은 파서를 쓰되 <b>덮어쓰는 범위가 다르다.</b> 여기서는 조건·서류·
	 * 자소서·면접·제출방식만 손대고 제목·기간·금액은 건드리지 않는다. 모델이 그것들을 다시
	 * 추측하게 두면 멀쩡한 값을 잃는다.
	 *
	 * <p>대상은 모집 중인 것뿐이다. 마감된 3,571건은 사용자에게 보이지 않으므로 크레딧을 쓸
	 * 이유가 없다.
	 */
	@Transactional
	public NoticeParsingResponse parseKosafConditions(int limit, boolean dryRun) {
		int size = Math.min(Math.max(limit, 1), MAX_BATCH_SIZE);
		List<RawScholarship> targets = rawScholarshipRepository.findOpenPublicDataTargets(
				PageRequest.of(0, size));

		int parsed = 0;
		int skipped = 0;
		int failed = 0;
		List<NoticeParsingResponse.Item> items = new ArrayList<>();

		for (RawScholarship raw : targets) {
			if (raw.isDismissed()) {
				// 대상 쿼리가 이미 빼지만, 조회와 처리 사이에 만료 처리된 경우까지 막는다.
				log.info("[KosafConditions] 만료 처리된 원본 건너뜀 rawId={}", raw.getId());
				skipped++;
				items.add(item(raw, ParseStatus.SKIPPED.name(), null, null, "만료 처리된 원본이라 건너뛰었습니다."));
				continue;
			}
			try {
				String body = KosafNoticeText.bodyOf(raw.getRawJson());
				String title = KosafNoticeText.titleOf(raw.getRawJson());
				if (body.isBlank()) {
					skipped++;
					items.add(item(raw, ParseStatus.SKIPPED.name(), title, null,
							"자격·서류 칸이 모두 비어 있습니다(해당없음·홈페이지 참고)."));
					continue;
				}
				String response = callWithRetry(title, body, List.of(), raw.getId());
				Optional<ParsedNotice> maybe = parser.readResponse(response);
				if (maybe.isEmpty()) {
					failed++;
					items.add(failedItem(raw, title, null, "LLM 응답을 읽지 못했습니다.", AdminJobFailureType.PARSE));
					continue;
				}
				ParsedNotice notice = maybe.get();
				Scholarship scholarship = raw.getScholarship();

				if (!dryRun) {
					// 기존 값은 필드를 유형에 그대로 꽂아 만든 것이라 같은 조건이 두 번 들어가고
					// "기타" 같은 값이 조건 행이 돼 있었다. 지우고 다시 채운다(조건은 storeEligibility).
					scholarshipDocumentRepository.deleteByScholarship(scholarship);
					boolean seeElsewhere = SEE_HOMEPAGE.matcher(String.valueOf(raw.getRawJson())).find();
					storeEligibility(scholarship, notice, body, title, seeElsewhere);
					storeDocuments(scholarship, notice.safeDocuments());
                    timelineService.mergeFromParsed(scholarship, notice, body, SelectionScheduleAssembler.today());
					// 공고종류는 채우지 않는다 — 공공데이터는 전부 모집 공고다.
					UnivNoticeLlmParser.Requirement essay = parser.resolveRequirement(
							notice.essayRequirement(), notice.essayEvidence(), body, title);
					UnivNoticeLlmParser.Requirement interview = parser.resolveRequirement(
							notice.interviewRequirement(), notice.interviewEvidence(), body, title);
					UnivNoticeLlmParser.Submission submission =
							parser.resolveSubmission(notice, body, title);
					scholarship.applyLlmSupplement(essay.level(), essay.evidence(),
							interview.level(), interview.evidence(),
							submission.method(), submission.channel(), submission.evidence(), notice.contact());
					saveLog(raw, new UnivNoticeLlmParser.ExtractedBody(body, false, body.length()),
							ParseStatus.PARSED, notice, null, "공공데이터 조건 보강");
				}
				parsed++;
				items.add(item(raw, ParseStatus.PARSED.name(), title, null,
						"조건 " + parser.resolveConditions(notice, body).size()
								+ "건 · 서류 " + notice.safeDocuments().size() + "건"));
			} catch (Exception e) {
				log.warn("[KosafConditions] 파싱 실패 rawId={} : {}", raw.getId(), e.getMessage());
				failed++;
				AdminJobFailureType type = failureTypeOf(e);
				items.add(failedItem(raw, null, null, LlmFailureClassifier.prefix(type) + e.getMessage(), type));
			}
		}

		log.info("[KosafConditions] 대상={} 정제={} 스킵={} 실패={} dryRun={}",
				targets.size(), parsed, skipped, failed, dryRun);
		return new NoticeParsingResponse(targets.size(), parsed, skipped, failed, dryRun, items);
	}

	/** 대상이 정해진 뒤의 처리. 어떻게 골랐든 이 다음은 같다. */
	private NoticeParsingResponse run(List<RawScholarship> targets, boolean reparse, boolean dryRun) {
		int parsed = 0;
		int skipped = 0;
		int failed = 0;
		List<NoticeParsingResponse.Item> items = new ArrayList<>();

		for (RawScholarship raw : targets) {
			if (raw.isDismissed()) {
				// 관리자가 만료 처리한 원본. rawIds 로 직접 골라 보내도(선택 LLM 재처리) 다시 파싱하지 않는다.
				log.info("[UnivLlmParsing] 만료 처리된 원본 건너뜀 rawId={}", raw.getId());
				skipped++;
				items.add(item(raw, ParseStatus.SKIPPED.name(), null, describePeriod(raw.getScholarship()),
						"만료 처리된 원본이라 건너뛰었습니다. 다시 처리하려면 먼저 되돌리세요."));
				continue;
			}
			try {
				Outcome outcome = parseOne(raw, dryRun);
				items.add(outcome.item());
				switch (outcome.status()) {
					case PARSED -> parsed++;
					case SKIPPED, IMAGE_ONLY -> skipped++;
					default -> failed++;
				}
			} catch (Exception e) {
				// 한 건이 실패해도 배치 전체를 멈추지 않는다. 다음 실행에서 재시도된다.
				log.warn("[UnivLlmParsing] 파싱 실패 rawId={} : {}", raw.getId(), e.getMessage());
				AdminJobFailureType type = failureTypeOf(e);
				if (!dryRun) {
					raw.markFailed(LlmFailureClassifier.prefix(type) + "LLM 파싱 실패: " + e.getMessage());
				}
				failed++;
				items.add(failedItem(raw, null, null, e.getMessage(), type));
			}
		}

		log.info("[UnivLlmParsing] 대상={} 정제={} 스킵={} 실패={} reparse={} dryRun={}",
				targets.size(), parsed, skipped, failed, reparse, dryRun);
		return new NoticeParsingResponse(targets.size(), parsed, skipped, failed, dryRun, items);
	}


	/**
	 * LLM 호출. 형식 오류로 보이는 실패만 한 번 더 시도한다.
	 *
	 * <p>재시도가 의미 있는 실패와 없는 실패를 나눈다. 응답이 {@code max_tokens} 에서 잘린 경우는
	 * 같은 요청이 같은 지점에서 다시 잘리므로 재시도가 토큰만 태운다. 반면 형식이 깨지거나
	 * 일시적 오류로 실패한 경우는 모델이 매번 조금씩 다르게 답하므로 한 번 더 부르면 대개 풀린다.
	 */
	private String callWithRetry(String noticeTitle, String bodyText, List<String> attachments,
			Long rawId) {
		try {
			return llmClient.chat(parser.buildRequest(noticeTitle, bodyText, attachments));
		} catch (CustomException e) {
			if (e.getErrorCode() == ErrorCode.LLM_RESPONSE_TRUNCATED) {
				throw e;
			}
			log.info("[UnivLlmParsing] LLM 호출 실패, 1회 재시도합니다. rawId={} reason={}",
					rawId, e.getErrorCode());
			return llmClient.chat(parser.buildRequest(noticeTitle, bodyText, attachments));
		}
	}

	/** 실패 사유를 사람이 읽고 조치할 수 있는 문장으로 만든다. */
	private String describeLlmFailure(CustomException e, UnivNoticeLlmParser.ExtractedBody extracted) {
		if (e.getErrorCode() == ErrorCode.LLM_RESPONSE_TRUNCATED) {
			return "LLM 응답이 토큰 상한에서 잘렸습니다(재시도 무의미, max_tokens 상향 필요).";
		}
		if (extracted.truncated()) {
			return "본문이 상한을 넘어 잘린 상태에서 LLM 호출 실패: " + e.getErrorCode();
		}
		return "LLM 호출 실패: " + e.getErrorCode();
	}

	/**
	 * 파싱 1회를 기록한다. 실패해도 배치를 멈추지 않는다 — 기록이 본 작업을 막으면 안 된다.
	 *
	 * <p>성공은 정제 결과를, 실패는 응답 원문을 남긴다. 실패 시엔 정제 객체가 없으므로
	 * 원문이 유일한 단서다.
	 */
	private void saveLog(RawScholarship raw, UnivNoticeLlmParser.ExtractedBody extracted,
			ParseStatus status, ParsedNotice notice, String rawResponse, String message) {
		try {
			String parsedJson = notice == null ? null : objectMapper.writeValueAsString(notice);
			noticeParseLogRepository.save(NoticeParseLog.builder()
					.rawScholarshipId(raw.getId())
					.status(status)
					.modelId(llmProperties.parserModel())
					.promptVersion(UnivNoticeLlmParser.PROMPT_VERSION)
					.bodyTruncated(extracted.truncated())
					// 본문이 포스터뿐이라 alt 로 대체한 건 나중에 OCR 대상이 된다.
					.bodyFromImageAlt(parser.isBodyFromImageAlt(raw.getRawHtml()))
					.bodyLength(extracted.originalLength())
					// 모델이 실제로 본 글. 검증할 때 원본을 다시 벗겨 재현하면 오진한다.
					.bodyText(extracted.text())
					.parsedJson(parsedJson)
					.rawResponse(rawResponse)
					.errorMessage(message)
					.build());
		} catch (Exception e) {
			log.warn("[UnivLlmParsing] 파싱 이력 저장 실패 rawId={} : {}", raw.getId(), e.getMessage());
		}
	}

	private Outcome parseOne(RawScholarship raw, boolean dryRun) {
		String beforePeriod = describePeriod(raw.getScholarship());

		String htmlTitle = parser.extractTitle(raw.getRawHtml()).orElse(null);
		LocalDate referenceDate = raw.getCrawledAt() == null
				? SelectionScheduleAssembler.today() : raw.getCrawledAt().toLocalDate();
		Optional<UnivNoticeLlmParser.ExtractedBody> body = parser.extractBody(raw.getRawHtml());
		TemporalParseResult.Period titlePeriod = body.isEmpty()
				? temporalParser.resolveExplicitRecruitmentPeriod(htmlTitle, "", referenceDate) : null;
		if (body.isEmpty() && titlePeriod == null) {
            // 이미지 전용 공고도 이미 연결된 장학금의 잘못된 자동 포스터는 LLM 없이 바로 교정할 수 있다.
            if (!dryRun && raw.getScholarship() != null && !raw.getScholarship().isDeleted()) {
                storePoster(raw, raw.getScholarship(), raw.getScholarship().getTitle());
            }
			// 포스터 이미지뿐인 공지는 따로 표시한다. 내용이 없는 게 아니라 형식이 달라서,
			// 나중에 OCR·이미지 모델을 붙이면 살릴 수 있는 대상이다.
			boolean imageOnly = parser.isImageOnly(raw.getRawHtml());
			String reason = imageOnly
					? "본문이 포스터 이미지뿐입니다(OCR·이미지 모델 대상)."
					: "본문을 추출할 수 없습니다.";
			ParseStatus status = imageOnly ? ParseStatus.IMAGE_ONLY : ParseStatus.SKIPPED;
			if (!dryRun) {
				raw.markSkipped(reason, status);
				// 건너뛴 것도 "이 판으로 처리했다"는 사실이다. 남기지 않으면 프롬프트 버전으로
				// 대상을 고를 때 매번 다시 뽑혀, 100칸 중 절반을 건너뛰기만 하다 끝난다.
				// 실제로 다섯 배치에서 500칸을 쓰고 397건만 처리했다.
				saveLog(raw, EMPTY_BODY, status, null, null, reason);
			}
			return new Outcome(status,
					item(raw, status.name(), null, beforePeriod, reason));
		}

		if (titlePeriod != null && raw.getScholarship() != null) {
			Scholarship existing = shareableTarget(raw);
			if (existing != null) {
				return applyTitlePeriod(raw, existing, titlePeriod, beforePeriod, dryRun);
			}
		}

		UnivNoticeLlmParser.ExtractedBody extracted = body.orElse(EMPTY_BODY);
		String bodyText = extracted.text();
		if (extracted.truncated()) {
			log.info("[UnivLlmParsing] 본문이 잘렸습니다. rawId={} 원본={}자", raw.getId(), extracted.originalLength());
		}

		String response;
		try {
			response = callWithRetry(htmlTitle, bodyText,
					parser.extractAttachments(raw.getRawHtml()), raw.getId());
		} catch (CustomException e) {
			AdminJobFailureType type = failureTypeOf(e);
			// 크레딧 부족·인증 오류는 말머리를 붙인다. 실패 재처리 화면에서 원인이 바로 보이도록.
			String reason = LlmFailureClassifier.prefix(type) + describeLlmFailure(e, extracted);
			if (!dryRun) {
				raw.markFailed(reason);
				saveLog(raw, extracted, ParseStatus.FAILED, null, null, reason);
			}
			return new Outcome(ParseStatus.FAILED, failedItem(raw, null, beforePeriod, reason, type));
		}

		Optional<ParsedNotice> maybeNotice = parser.readResponse(response);
		if (maybeNotice.isEmpty()) {
			String reason = extracted.truncated()
					? "본문이 상한을 넘어 잘린 상태에서 응답 파싱 실패(재시도 무의미)."
					: "LLM 응답을 JSON 으로 읽지 못했습니다.";
			if (!dryRun) {
				raw.markFailed(reason);
				saveLog(raw, extracted, ParseStatus.FAILED, null, response, reason);
			}
			return new Outcome(ParseStatus.FAILED,
					failedItem(raw, null, beforePeriod, reason, AdminJobFailureType.PARSE));
		}

		ParsedNotice notice = maybeNotice.get();
		var verified = temporalParser.resolveRecruitmentPeriod(htmlTitle, bodyText, referenceDate, notice);
		Optional<UnivNoticeLlmParser.Period> period = Optional.ofNullable(verified)
				.map(UnivNoticeLlmParsingService::toStoredPeriod);
		// LLM 이 제목을 못 냈으면 게시판에서 뽑은 제목을 쓴다. 출처·번호로 만든 이름은 마지막 수단이다.
		String title = firstNonBlank(notice.title(), htmlTitle, fallbackTitle(raw));
		String afterPeriod = verified == null ? null : formatCandidate(verified.start()) + " ~ " + formatCandidate(verified.end());
		String note = period.isEmpty() ? "기간 미확보(근거 없음·라벨 불일치·범위 초과 중 하나)" : null;

		// dryRun 도 조건·서류·포스터를 세어 돌려준다. 제목과 기간만 보면 파서가 하는 일의
		// 절반밖에 확인할 수 없다 — 조건 추출이 통째로 망가져도 멀쩡해 보인다.
		int conditionCount = parser.resolveConditions(notice, bodyText).size();
		int documentCount = notice.safeDocuments().size();
		int timelineCount = NoticeTimelineParser.withSourceEvidence(notice, bodyText, referenceDate).size();
		boolean posterFound = NoticeHtmlExtractor.posterUrl(
				org.jsoup.Jsoup.parse(raw.getRawHtml(),
						raw.getSourceUrl() == null ? "" : raw.getSourceUrl())) != null;

		if (dryRun) {
			return new Outcome(ParseStatus.PARSED, item(raw, "PARSED", title, beforePeriod,
                    afterPeriod, conditionCount, documentCount, posterFound, note).withTimelineCount(timelineCount));
		}

		Scholarship scholarship = upsert(raw, notice, title, bodyText, period.orElse(null), htmlTitle);
		raw.markParsed(scholarship);
		saveLog(raw, extracted, ParseStatus.PARSED, notice, null, note);
		scholarship.assignPostingSchool(schoolResolver.byName(PostingSchools.nameOf(raw.getSource())));
		storeEligibility(scholarship, notice, bodyText, htmlTitle,
				extracted.truncated() || body.isEmpty() || parser.isBodyFromImageAlt(raw.getRawHtml()));
		storeDocuments(scholarship, notice.safeDocuments());
        timelineService.mergeFromParsed(scholarship, notice, bodyText, referenceDate);
		storePoster(raw, scholarship, title);

		return new Outcome(ParseStatus.PARSED, item(raw, "PARSED", title, beforePeriod,
                afterPeriod, conditionCount, documentCount, posterFound, note).withTimelineCount(timelineCount));
	}

	private Outcome applyTitlePeriod(RawScholarship raw, Scholarship existing, TemporalParseResult.Period verified,
			String beforePeriod, boolean dryRun) {
		String note = "제목에서 확인한 모집기간만 반영";
		String afterPeriod = formatCandidate(verified.start()) + " ~ " + formatCandidate(verified.end());
		if (!dryRun) {
			var period = toStoredPeriod(verified);
			existing.applyVerifiedRecruitmentPeriod(period.start(), period.end());
			raw.markParsed(existing);
			saveLog(raw, EMPTY_BODY, ParseStatus.PARSED, null, null, note);
		}
		return new Outcome(ParseStatus.PARSED, item(raw, "PARSED", existing.getTitle(), beforePeriod,
				afterPeriod, 0, 0, false, note));
	}

	private static UnivNoticeLlmParser.Period toStoredPeriod(TemporalParseResult.Period period) {
		var start = period.start();
		var end = period.end();
		return new UnivNoticeLlmParser.Period(
				start == null ? null : start.date().atTime(start.time() == null ? LocalTime.MIDNIGHT : start.time()),
				end.date().atTime(end.time() == null ? LocalTime.of(23, 59, 59) : end.time()));
	}

	/**
	 * 정제 데이터를 만들거나 덮어쓴다.
	 *
	 * <p>이미 이 원본에 연결된 장학금이 있으면(재파싱) 그 행을 갱신한다. dedupKey 로 새로 찾지 않는
	 * 이유는, 재파싱으로 제목·기간이 바뀌면 dedupKey 도 바뀌어 같은 공고에 행이 하나 더 생기기 때문이다.
	 */
	private Scholarship upsert(RawScholarship raw, ParsedNotice notice, String title,
			String bodyText, UnivNoticeLlmParser.Period period, String noticeTitle) {
		// 첨부 파일명도 근거로 인정한다. 본문을 첨부에만 싣는 게시판에서는 그게 유일한 단서다.
		List<String> attachments = parser.extractAttachments(raw.getRawHtml());
		UnivNoticeLlmParser.Requirement essay = parser.resolveRequirement(
				notice.essayRequirement(), notice.essayEvidence(), bodyText, noticeTitle, attachments);
		UnivNoticeLlmParser.Requirement interview = parser.resolveRequirement(
				notice.interviewRequirement(), notice.interviewEvidence(), bodyText, noticeTitle,
				attachments);
		UnivNoticeLlmParser.Submission submission = parser.resolveSubmission(notice, bodyText, noticeTitle);
		NoticeKind kind = parser.resolveNoticeKind(notice.noticeKind());
		boolean combined = Boolean.TRUE.equals(notice.combined());

		String provider = firstNonBlank(notice.provider(), raw.getSource());
		ScholarshipType type = parser.resolveType(notice.scholarshipType());
		LocalDateTime startAt = period == null ? null : period.start();
		LocalDateTime endAt = period == null ? null : period.end();
		String description = bodyText.length() > MAX_DESCRIPTION_CHARS
				? bodyText.substring(0, MAX_DESCRIPTION_CHARS)
				: bodyText;

		Scholarship existing = shareableTarget(raw);
		if (existing != null) {
			if (existing.isPeriodLocked() && !existing.isDeletedByAdmin()) {
				log.info("[UnivLlmParsing] 모집기간 수기 고정 — 기간 갱신 건너뜀 scholarshipId={}", existing.getId());
			}
			existing.applyLlmParsed(cleanTitle(title), provider, notice.summary(), description,
					type, period == null ? existing.getApplicationStartAt() : startAt,
					period == null ? existing.getApplicationEndAt() : endAt,
					parser.resolveSelectionCount(notice.selectionCount()),
					parser.resolveAmount(notice.amount()),
					raw.getSourceUrl(),
					essay.level(), essay.evidence(), interview.level(), interview.evidence(),
					kind, combined, submission.method(), submission.channel(), submission.evidence(), notice.contact());
			assignSchool(existing, provider);
			// 재파싱은 조건·서류를 다시 만든다. 옛 값이 남으면 새 파싱 결과와 섞인다. 조건은 storeEligibility 가 지운다.
			scholarshipDocumentRepository.deleteByScholarship(existing);
			return existing;
		}

		String dedupKey = ScholarshipDedupKey.of(raw.getSource(), raw.getSourceId());
		Scholarship saved = scholarshipRepository.findByDedupKey(dedupKey).orElseGet(() ->
				scholarshipRepository.save(Scholarship.builder()
						.title(cleanTitle(title))
						.provider(provider)
						.summary(notice.summary())
						.description(description)
						.scholarshipType(type)
						.applicationStartAt(startAt)
						.applicationEndAt(endAt)
						.recruitmentStatus(resolveStatus(startAt, endAt))
						.selectionCount(parser.resolveSelectionCount(notice.selectionCount()))
						.amount(parser.resolveAmount(notice.amount()))
						.primarySource(raw.getSource())
						.essayRequirement(essay.level())
						.essayEvidence(essay.evidence())
						.interviewRequirement(interview.level())
						.interviewEvidence(interview.evidence())
						.noticeKind(kind)
						.combined(combined)
						.submissionMethod(submission.method())
						.submissionChannel(submission.channel())
						.submissionEvidence(submission.evidence())
						.contact(notice.contact())
						.dedupKey(dedupKey)
						.homepageUrl(raw.getSourceUrl())
						.build()));
		assignSchool(saved, provider);
		return saved;
	}

	/**
	 * 공고를 낸 학교를 지정한다. 해석하지 못하면 비워 둔다.
	 *
	 * <p>대학 공지 수집은 사이트별로 도는데, 그때 아는 "어느 대학인지"가 지금까지 {@code provider}
	 * 문자열로만 남아 있었다. 추천에서 표기 차이("인천대"/"인천대학교")로 대조가 빗나가던 원인이다.
	 *
	 * <p>이미 지정돼 있으면 건드리지 않는다. 관리자가 손으로 고친 값을 재파싱이 되돌리면 안 된다.
	 */
	private void assignSchool(Scholarship scholarship, String provider) {
		if (scholarship == null || scholarship.getSchool() != null) {
			return;
		}
		com.wishconnect.domain.common.entity.School school = schoolResolver.byName(provider);
		if (school != null) {
			scholarship.assignSchool(school);
		}
	}

	/**
	 * 자격조건을 저장한다. 유형 판별과 문장 선별은 LLM 이 하고, 검증은 파서가 끝낸 상태로 들어온다.
	 *
	 * <p>정규식 추출기는 미리 정한 패턴에 걸리는 문장만 잡아서, 대학 공지의 서술형 자격 요건
	 * (예: "가계 곤란으로 학업 유지가 어려운 자")을 통째로 놓쳤다. 문맥 판별은 LLM 이 낫다.
	 *
	 * <p>수치와 단위는 {@link ConditionCriterionParser} 가 인용문에서 읽는다.
	 */
	private List<ScholarshipCondition> storeConditions(Scholarship scholarship,
			List<UnivNoticeLlmParser.ResolvedCondition> resolved, String bodyText) {
		List<ScholarshipCondition> conditions = resolved.stream()
				.flatMap(condition -> toEntities(scholarship, condition, bodyText).stream())
				.toList();
		if (!conditions.isEmpty()) {
			scholarshipConditionRepository.saveAll(conditions);
		}
		return conditions;
	}

	/**
	 * 대상 학교와 조건을 다시 만들고 자격 데이터 상태를 정한다. 관리자가 잠근 공고는 아무것도 바꾸지 않는다.
	 *
	 * @param incompleteSource 모델이 원문 전체를 보지 못했는지(본문 잘림, 이미지 대체 문구, 홈페이지 참고)
	 */
	private void storeEligibility(Scholarship scholarship, ParsedNotice notice, String bodyText, String title,
			boolean incompleteSource) {
		if (scholarship.isEligibilityLocked()) {
			log.info("[UnivLlmParsing] 자격 정보 잠금 — 조건·대상 학교 갱신 건너뜀 scholarshipId={}", scholarship.getId());
			return;
		}
		scholarshipConditionRepository.deleteByScholarship(scholarship);
		TargetSchoolExtractor.Result target = TargetSchoolExtractor.extract(
				notice, bodyText, title, scholarship.getPostingSchool(), schoolResolver);
		scholarship.changeTargetSchools(target.scope(), target.schools(), target.evidence());
		List<ScholarshipCondition> conditions =
				storeConditions(scholarship, parser.resolveConditions(notice, bodyText), bodyText);

		boolean needsReview = incompleteSource
				|| Boolean.TRUE.equals(notice.combined())
				|| target.scope() == TargetSchoolScope.UNKNOWN
				|| parser.hasDroppedConditions(notice, bodyText)
				|| TargetSchoolExtractor.hasUnstoredLimit(target, conditions.stream()
						.map(ScholarshipCondition::getConditionType).collect(java.util.stream.Collectors.toSet()))
				|| ELIGIBILITY_IN_ATTACHMENT.matcher(bodyText).find();
		boolean limited = target.scope() != TargetSchoolScope.NATIONWIDE
				|| conditions.stream().anyMatch(condition -> condition.getNecessity() == ConditionNecessity.REQUIRED);
		String openEvidence = notice.noRestrictionsEvidence();
		if (needsReview) {
			scholarship.changeEligibilityDataStatus(DataStatus.REVIEW_REQUIRED, null);
		} else if (limited) {
			scholarship.changeEligibilityDataStatus(DataStatus.EXTRACTED, null);
		} else if (openEvidence != null && NO_RESTRICTIONS.matcher(openEvidence).find()
				&& UnivNoticeLlmParser.isEvidenceGrounded(openEvidence, bodyText)
				&& !ConditionCriterionParser.isCutFromAlternative(openEvidence, bodyText)) {
			scholarship.changeEligibilityDataStatus(DataStatus.NO_RESTRICTIONS,
					openEvidence.replaceAll("\\s+", " ").trim());
		} else {
			// 조건을 못 찾은 것과 제한이 없는 것은 다르다.
			scholarship.changeEligibilityDataStatus(DataStatus.REVIEW_REQUIRED, null);
		}
	}

	/**
	 * 1단계 결과를 조건 행으로 만든다.
	 *
	 * <p>{@code autoExtracted = true} 로 둔다. 이 값의 실제 의미는 "수치 구조화를 시도했는가"이고,
	 * 2단계(ConditionExtractionService)가 {@code autoExtracted=false AND value_int IS NULL} 로
	 * 대상을 고르기 때문이다. 1단계가 본문 맥락을 보며 값까지 뽑았으므로, 값을 못 찾았더라도
	 * evidence 만 보는 2단계가 다시 집어가면 오히려 없는 숫자를 만들어낼 위험이 있다.
	 * 그래서 대학공지는 여기서 끝내고 2단계는 공공데이터 전용으로 남긴다.
	 */
	private List<ScholarshipCondition> toEntities(Scholarship scholarship,
			UnivNoticeLlmParser.ResolvedCondition condition, String bodyText) {
		// 수치는 모델 답이 아니라 인용문에서 읽는다. 단위를 모르는 숫자를 저장하지 않기 위해서다.
		List<ScholarshipCondition> entities = StructuredConditionFactory.create(scholarship, condition.type(),
				condition.snippet(), condition.necessity(), true, false);
		boolean cut = condition.snippet().length() >= UnivNoticeLlmParser.MAX_SNIPPET_CHARS
				|| ConditionCriterionParser.isCutFromAlternative(condition.snippet(), bodyText);
		for (ScholarshipCondition entity : entities) {
			entity.applyRoute(condition.route().scope(), condition.route().number(), condition.route().name());
			if (REF_TYPES.contains(condition.type())) {
				StructuredConditionFactory.applyReferences(entity, condition.refLabels(),
						conditionRefResolver.resolve(condition.type(), condition.refLabels()),
						conditionRefResolver.resolvesAll(condition.type(), condition.refLabels()));
			}
			if (cut) {
				StructuredConditionFactory.markUnsupported(entity);
			}
		}
		return entities;
	}

	/** 제출서류는 LLM 이 뽑은 목록을 쓴다. 서류명은 문맥 이해가 필요해 정규식보다 LLM 이 낫다. */
	private void storeDocuments(Scholarship scholarship, List<String> names) {
		LinkedHashSet<String> unique = new LinkedHashSet<>();
		for (String name : names) {
			String cleaned = name == null ? "" : name.replaceAll("\\s+", " ").trim();
			if (cleaned.length() >= 2 && cleaned.length() <= 80) {
				unique.add(cleaned);
			}
			if (unique.size() >= MAX_DOCUMENTS) {
				break;
			}
		}
		if (unique.isEmpty()) {
			return;
		}
		List<ScholarshipDocument> documents = new ArrayList<>();
		int order = 0;
		for (String name : unique) {
			documents.add(ScholarshipDocument.builder()
					.scholarship(scholarship)
					.name(name)
					.essay(ESSAY_DOCUMENT.matcher(name).find())
					.displayOrder(order++)
					.build());
		}
		scholarshipDocumentRepository.saveAll(documents);
	}

	/**
	 * 모집 상태를 날짜로 정한다.
	 *
	 * <p>마감일을 안 보고 있었다. 그래서 이미 끝난 공고도 OPEN 으로 저장돼, 배치가 다음 날
	 * 정리할 때까지 하루 종일 노출됐다 — 재파싱을 한 번 돌릴 때마다 30건씩 되살아났다.
	 *
	 * <p>마감일이 아예 없는 것은 날짜로 판정할 수 없다. 자동으로 닫지 않고 관리자가 확인하도록
	 * {@link RecruitmentStatus#ALWAYS_OPEN} 으로 둔다.
	 */
	private RecruitmentStatus resolveStatus(LocalDateTime startAt, LocalDateTime endAt) {
		LocalDateTime now = LocalDateTime.now(ZoneId.of("Asia/Seoul"));
		if (startAt != null && now.isBefore(startAt)) {
			return RecruitmentStatus.UPCOMING;
		}
		if (endAt == null) {
			return RecruitmentStatus.ALWAYS_OPEN;
		}
		return now.isAfter(endAt) ? RecruitmentStatus.CLOSED : RecruitmentStatus.OPEN;
	}

	private NoticeParsingResponse.Item failedItem(RawScholarship raw, String title, String beforePeriod,
			String note, AdminJobFailureType type) {
		return new NoticeParsingResponse.Item(raw.getId(), raw.getSource(), raw.getSourceUrl(),
				"FAILED", title, beforePeriod, null, 0, 0, false, note, type == null ? null : type.name());
	}

	/** LLM 원인이면 크레딧·인증·일반으로, 아니면 기타로 나눈다. */
	private static AdminJobFailureType failureTypeOf(Throwable e) {
		AdminJobFailureType type = LlmFailureClassifier.classify(e);
		return type == null ? AdminJobFailureType.OTHER : type;
	}

	private NoticeParsingResponse.Item item(RawScholarship raw, String status, String title,
			String beforePeriod, String note) {
		return item(raw, status, title, beforePeriod, null, 0, 0, false, note);
	}

	private NoticeParsingResponse.Item item(RawScholarship raw, String status, String title,
			String beforePeriod, String afterPeriod, int conditionCount, int documentCount,
			boolean posterFound, String note) {
		return new NoticeParsingResponse.Item(raw.getId(), raw.getSource(), raw.getSourceUrl(),
				status, title, beforePeriod, afterPeriod,
				conditionCount, documentCount, posterFound, note);
	}

	private static String describePeriod(Scholarship scholarship) {
		if (scholarship == null) {
			return null;
		}
		if (scholarship.getApplicationStartAt() == null && scholarship.getApplicationEndAt() == null) {
			return null;
		}
		return format(scholarship.getApplicationStartAt()) + " ~ "
				+ format(scholarship.getApplicationEndAt());
	}

	private static String format(LocalDateTime value) {
		return value == null ? "" : value.toLocalDate().toString();
	}

	private static String formatCandidate(TemporalParseResult.Point point) {
		if (point == null) return "";
		return point.time() == null ? point.date().toString() : point.date() + " " + point.time();
	}

	/** LLM 이 제목을 못 뽑은 경우의 최후 수단. 제목은 NOT NULL 이라 비울 수 없다. */
	/** 컬럼 길이를 넘는 값이 와도 저장이 실패하지 않게 자른다. */
	private static String trimTo(String value, int max) {
		if (value == null || value.isBlank()) {
			return null;
		}
		String cleaned = value.replaceAll("\\s+", " ").trim();
		return cleaned.length() <= max ? cleaned : cleaned.substring(0, max);
	}

	/** 마지막 수단. 여기까지 오면 사용자에게 "UNIV_KONKUK 공고 1200120" 이 보인다. */
	private static String fallbackTitle(RawScholarship raw) {
		return raw.getSource() + " 공고 " + raw.getSourceId();
	}

	private static String cleanTitle(String title) {
		String cleaned = title.replaceAll("\\s+", " ").trim();
		return cleaned.length() > 490 ? cleaned.substring(0, 490) : cleaned;
	}

	/** 앞에서부터 비어 있지 않은 첫 값. 제목은 LLM → 게시판 → 출처·번호 순으로 떨어진다. */
	private static String firstNonBlank(String... values) {
		for (String value : values) {
			if (value != null && !value.isBlank()) {
				return value.trim();
			}
		}
		return null;
	}

	/**
	 * 이 공지가 <b>단독으로</b> 쓰는 장학금 행. 다른 공지와 공유 중이면 null 을 내 새 행을 만들게 한다.
	 *
	 * <p>운영에서 한 장학금 행을 공지 9건이 함께 가리키는 것을 발견했다. 정규식 파서가 제목을
	 * 못 뽑아 페이지의 공유 버튼 문구("대학공지 공유팝업 열기 카카오 공유하기…")를 제목으로 넣는
	 * 바람에, 서로 다른 공지가 같은 제목 → 같은 dedupKey 로 한 행에 묶인 것이다.
	 *
	 * <p>이 상태로 재파싱하면 <b>같은 행을 순서대로 덮어써</b> 마지막 공지만 남는다. 실제로
	 * 앞서 뽑아낸 모집기간이 뒤 공지의 빈 값에 지워졌다. 공유를 끊고 각자 행을 갖게 해야 한다 —
	 * LLM 은 제목·기간을 제대로 뽑으므로 새 dedupKey 는 서로 갈린다.
	 *
	 * <p>공유를 끊어도 옛 행은 남는다. 아무 공지도 가리키지 않게 되면 관리자 화면에서 정리한다.
	 */
	/**
	 * 공지에 실린 포스터 이미지를 장학금에 붙인다.
	 *
	 * <p>예전에는 수집기가 했다. 수집기가 더는 {@code scholarship} 을 만들지 않으므로
	 * 붙일 대상이 생기는 시점인 여기로 옮겼다.
	 *
	 * <p>실패해도 파싱을 깨뜨리지 않는다. 포스터가 없으면 카드가 밋밋할 뿐이지만,
	 * 이미지 하나 때문에 공고 자체가 안 들어오면 그게 더 큰 손해다.
	 */
	private void storePoster(RawScholarship raw, Scholarship scholarship, String title) {
		try {
			String baseUri = raw.getSourceUrl() == null ? "" : raw.getSourceUrl();
			String posterUrl = NoticeHtmlExtractor.posterUrl(
					org.jsoup.Jsoup.parse(raw.getRawHtml(), baseUri));
			if (posterUrl == null) {
				return;
			}
			imageStorageService.storeFromUrl(posterUrl, "scholarship/llm",
					ImageStorageService.ENTITY_TYPE_SCHOLARSHIP, scholarship.getId(), title);
		} catch (RuntimeException e) {
			log.warn("[UnivLlmParsing] 포스터 저장 실패(무시). rawId={} 사유={}", raw.getId(), e.getMessage());
		}
	}

	private Scholarship shareableTarget(RawScholarship raw) {
		Scholarship existing = raw.getScholarship();
		if (existing == null) {
			return null;
		}
		long sharedBy = rawScholarshipRepository.countByScholarship(existing);
		if (sharedBy > 1) {
			log.warn("[UnivLlmParsing] 장학금 {}번을 공지 {}건이 공유 중이라 분리합니다. rawId={}",
					existing.getId(), sharedBy, raw.getId());
			return null;
		}
		return existing;
	}


	private record Outcome(ParseStatus status, NoticeParsingResponse.Item item) {
	}
}
