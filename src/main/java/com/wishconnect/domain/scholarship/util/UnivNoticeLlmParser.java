package com.wishconnect.domain.scholarship.util;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.wishconnect.domain.application.client.dto.LlmChatRequest;
import com.wishconnect.domain.application.client.dto.LlmMessage;
import com.wishconnect.domain.application.client.dto.LlmModel;
import com.wishconnect.domain.scholarship.dto.ConditionRouteData;
import com.wishconnect.domain.scholarship.dto.ParsedNotice;
import com.wishconnect.domain.scholarship.entity.ConditionNecessity;
import com.wishconnect.domain.scholarship.entity.ConditionOperator;
import com.wishconnect.domain.scholarship.entity.ConditionType;
import com.wishconnect.domain.scholarship.entity.NoticeKind;
import com.wishconnect.domain.scholarship.entity.RequirementLevel;
import com.wishconnect.domain.scholarship.entity.SubmissionChannel;
import com.wishconnect.domain.scholarship.entity.ScholarshipType;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.springframework.stereotype.Component;

/**
 * 대학 장학공지 본문을 LLM 으로 구조화하는 파서.
 *
 * <p>네트워크에 직접 나가지 않는다. 본문 추출 → 프롬프트 조립 → 응답 파싱 → 검증까지만 담당하고,
 * 실제 호출은 서비스가 {@code LlmClient} 로 수행한다. 덕분에 이 클래스는 크레딧 없이 단위 테스트가 된다.
 *
 * <p>설계에서 가장 신경 쓴 것은 <b>환각 방어</b>다. 잘못된 마감일은 모집 중인 공고를 마감 처리해
 * 노출에서 사라지게 만든다. "못 뽑는 것"보다 "틀리게 뽑는 것"이 훨씬 해로우므로,
 * 확신이 없으면 null 을 남기는 쪽으로 일관되게 기울였다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class UnivNoticeLlmParser {

	/**
	 * LLM 에 넘길 본문 최대 길이.
	 *
	 * <p>실측(수집 107건)에서 공고 본문은 평균 834자, 최대 2,000자 수준이다. 6,000자면 충분히 덮으면서
	 * 페이지 전체가 넘어가는 사고(한양대 raw_html 평균 346KB)를 막는 상한이 된다.
	 */
	private static final int MAX_BODY_CHARS = 6_000;

	/** 본문이 이보다 짧으면 파싱할 내용이 없다고 보고 호출 자체를 생략한다(토큰 낭비 방지). */
	private static final int MIN_BODY_CHARS = 50;

	/** 신청기간으로 인정할 최대 일수. 이보다 길면 근무기간·게시기간을 잘못 집은 것으로 본다. */
	private static final int MAX_PERIOD_DAYS = 300;

	/** 장학 금액 상한(원). 이보다 크면 예산 총액이나 누적 지원액을 집은 것이다. */
	private static final long MAX_AMOUNT = 100_000_000L;

	/** 선발 인원 상한. 이보다 크면 지원자 수나 무관한 숫자다. */
	private static final int MAX_SELECTION_COUNT = 10_000;

	/** 저장할 조건 최대 개수. 정규식 추출기(NoticeConditionExtractor)와 같은 상한을 쓴다. */
	private static final int MAX_CONDITIONS = 12;
	/** 통합 공고는 장학금마다 조건이 있어 더 많이 받는다. 잘린 조건이 있으면 전형을 나눌 수 없다. */
	private static final int MAX_COMBINED_CONDITIONS = 40;

	/** 조건 원문 최대 길이. 길면 조건과 무관한 내용이 섞여 들어온다. */
	public static final int MAX_SNIPPET_CHARS = 300;

	/**
	 * 파서 전용 응답 토큰 상한.
	 *
	 * <p>공용 기본값(4,096)으로는 조건 12개 + 각 조건의 원문 인용이 들어가면 잘린다.
	 * 잘린 응답은 재시도해도 같은 지점에서 잘리므로, 상한을 넉넉히 두는 편이 싸다.
	 */
	private static final int PARSER_MAX_TOKENS = 12_000;

	/**
	 * 프롬프트 개정 번호. 프롬프트를 고칠 때마다 올린다.
	 *
	 * <p>파싱 이력에 함께 저장한다. 이게 없으면 "프롬프트를 고쳤더니 좋아졌나"를 판단할 수 없다 —
	 * 결과만 쌓여 있고 무엇과 비교하는지 알 수 없기 때문이다.
	 */
	/**
	 * 프롬프트 판.
	 *
	 * <p><b>프롬프트를 고치면 반드시 함께 올린다.</b> 이 값으로 "이 건은 어떤 프롬프트로 뽑혔나" 를
	 * 되짚고, 재파싱 대상도 이걸로 고른다. 2026-08-18 에 이 규칙을 어겨 하루 동안 프롬프트를
	 * 다섯 번 고치는 내내 v2 로 뒀다 — 아침에 뽑힌 것과 저녁에 뽑힌 것이 같은 라벨을 달아
	 * 구분할 수 없게 됐다.
	 *
	 * <p>v3 은 새로 바꾼 게 아니라 <b>이미 바뀐 것에 이름을 붙인 것</b>이다. v2 대비:
	 * 제목 판별 기준과 제목 동봉 · 자소서/면접 판단 · 공지 종류(RECRUITMENT/RESULT/GUIDE) ·
	 * 통합 공고 · 제출 방식과 경로 · FINANCIAL_AID_TYPE 정의 축소.
	 */
    public static final String PROMPT_VERSION = "v11";


	/** 프롬프트에 나열한 조건 유형과 스키마 enum 이 어긋나지 않도록 한 곳에서 만든다. */
	private static final List<String> CONDITION_TYPE_NAMES = List.of(
			"INCOME_CRITERIA", "ACADEMIC_CRITERIA", "GRADE_LEVEL", "REGION_RESIDENCY",
			"MAJOR_FIELD", "SPECIFIC_QUALIFICATION", "RESTRICTION", "RECOMMENDATION_REQUIRED",
			"UNIVERSITY_TYPE", "FINANCIAL_AID_TYPE");

	/**
	 * 응답 형식을 강제하는 JSON Schema.
	 *
	 * <p>이걸 걸면 코드펜스·앞뒤 설명·타입 불일치가 <b>구조적으로 발생할 수 없다</b>.
	 * 아래 {@code readResponse} 의 방어 코드는 그래도 남겨 둔다 — 스키마는 형식만 보장하고
	 * 토큰 잘림과 거부는 여전히 막지 못하기 때문이다.
	 *
	 * <p>모든 필드를 nullable 로 두는 것이 이 파서의 원칙이라, 스키마에서도 각 타입에
	 * {@code null} 을 허용하고 {@code required} 로 전 필드를 요구한다. 구조화 출력은
	 * required 에 없는 필드를 아예 못 내보내므로, "값이 없으면 null" 을 표현하려면
	 * 이 조합이어야 한다.
	 */
	private static final Map<String, Object> RESPONSE_SCHEMA = Map.of(
			"type", "object",
			"additionalProperties", false,
			"required", List.of("title", "provider", "scholarshipType", "noticeKind", "combined",
					"submissionMethod", "submissionChannel", "submissionEvidence", "essayRequirement",
					"essayEvidence", "interviewRequirement", "interviewEvidence", "applicationStart",
					"applicationEnd", "periodEvidence", "selectionCount", "amount", "summary",
                    "documents", "conditions", "contact", "timeline",
					"targetSchoolScope", "targetSchoolNames", "targetSchoolEvidence", "noRestrictionsEvidence",
					"routes"),
			"properties", buildProperties());

	private static Map<String, Object> buildProperties() {
		Map<String, Object> properties = new LinkedHashMap<>();
		properties.put("title", nullable("string"));
		properties.put("provider", nullable("string"));
		properties.put("scholarshipType", nullableEnum("INTERNAL", "EXTERNAL", "WORK_STUDY"));
		properties.put("applicationStart", nullable("string"));
		properties.put("applicationEnd", nullable("string"));
		properties.put("periodEvidence", blankable());
		properties.put("selectionCount", nullable("integer"));
		properties.put("amount", nullable("integer"));
		properties.put("summary", nullable("string"));
		properties.put("noticeKind",
				nullableEnum("RECRUITMENT", "RESULT", "GUIDE", "NOT_SCHOLARSHIP"));
		properties.put("combined", Map.of("type", "boolean"));
		properties.put("submissionMethod", nullable("string"));
		properties.put("submissionChannel",
				nullableEnum("ONLINE", "EMAIL", "POST", "VISIT", "FAX", "MIXED", "THIRD_PARTY"));
		properties.put("submissionEvidence", blankable());
		properties.put("essayRequirement", nullableEnum("REQUIRED", "CONDITIONAL", "NOT_REQUIRED"));
		properties.put("essayEvidence", blankable());
		properties.put("interviewRequirement", nullableEnum("REQUIRED", "CONDITIONAL", "NOT_REQUIRED"));
		properties.put("interviewEvidence", blankable());
		properties.put("contact", nullable("string"));
		properties.put("documents", Map.of("type", "array", "items", Map.of("type", "string")));
		properties.put("conditions", Map.of(
				"type", "array",
				"items", Map.of(
						"type", "object",
						"additionalProperties", false,
						"required", List.of("type", "evidence", "necessity", "refLabels",
								"operator", "valueInt", "valueIntMax", "route"),
						"properties", conditionProperties())));
        Map<String, Object> timeline = new LinkedHashMap<>();
        timeline.put("stageCode", Map.of("type", "string", "enum",
                List.of("DOC_REVIEW", "DOC_RESULT", "INTERVIEW", "FINAL_RESULT", "PAYMENT", "CUSTOM")));
        timeline.put("dateType", Map.of("type", "string", "enum", List.of("SINGLE", "RANGE", "TBD")));
        for (String name : List.of("startDate", "endDate")) timeline.put(name, nullable("string"));
        // 원문 인용 칸은 빈 문자열로 "없음"을 표현한다(아래 BLANK_AS_NULL 참고).
        for (String name : List.of("dateText", "note")) timeline.put(name, blankable());
        timeline.put("evidence", Map.of("type", "string"));
        properties.put("timeline", Map.of("type", "array", "items", Map.of(
                "type", "object", "additionalProperties", false,
                "required", List.of("stageCode", "dateType", "startDate", "endDate", "dateText", "note", "evidence"),
                "properties", timeline)));
		// 유니온 한도(16개)를 늘리지 않도록 null 대신 UNKNOWN·빈 배열·빈 문자열로 "없음"을 받는다.
		properties.put("targetSchoolScope", Map.of("type", "string", "enum",
				List.of("UNKNOWN", "SPECIFIC", "PARTIAL", "NATIONWIDE")));
		properties.put("targetSchoolNames", Map.of("type", "array", "items", Map.of("type", "string")));
		properties.put("targetSchoolEvidence", blankable());
		properties.put("noRestrictionsEvidence", blankable());
		properties.put("routes", Map.of("type", "array", "items", Map.of("type", "string")));
		return properties;
	}

	private static Map<String, Object> conditionProperties() {
		Map<String, Object> properties = new LinkedHashMap<>();
		properties.put("type", Map.of("type", "string", "enum", CONDITION_TYPE_NAMES));
		properties.put("evidence", Map.of("type", "string"));
		properties.put("necessity", Map.of("type", "string", "enum", List.of("REQUIRED", "PREFERRED")));
		properties.put("refLabels", Map.of("type", "array", "items", Map.of("type", "string")));
		properties.put("operator", nullableEnum("GTE", "LTE", "BETWEEN", "EQ"));
		properties.put("valueInt", nullable("integer"));
		properties.put("valueIntMax", nullable("integer"));
		// 빈 문자열이 "어느 전형인지 모름"이다. 유니온 칸을 늘리지 않는다.
		properties.put("route", blankable());
		return properties;
	}

	private static Map<String, Object> nullable(String type) {
		return Map.of("type", List.of(type, "null"));
	}

	/**
	 * 값이 없으면 빈 문자열로 답하는 문자열 칸. 읽을 때 {@link #BLANK_AS_NULL} 이 null 로 되돌린다.
	 *
	 * <p>구조화 출력은 {@code ["string","null"]} 같은 유니온 타입 칸을 <b>16개까지만</b> 받는다
	 * ("Schemas contains too many parameters with union types", 400). 2026-10-28 부터 이 한도로 파싱이
	 * 전부 거절됐다(19개). 빈 문자열과 null 의 의미가 같은 원문 인용 칸을 이렇게 바꿔 한도 안으로 줄인다.
	 * 칸을 새로 nullable 로 추가할 때는 {@code UnivNoticeLlmParserTest} 의 유니온 개수 검사가 먼저 깨진다.
	 */
	private static Map<String, Object> blankable() {
		return Map.of("type", "string");
	}

	/** 스키마에서 빈 문자열로 "없음"을 받는 칸. 읽을 때 null 로 바꿔 이전과 같은 의미로 넘긴다. */
	private static final Set<String> BLANK_AS_NULL = Set.of(
			"periodEvidence", "submissionEvidence", "essayEvidence", "interviewEvidence",
			"targetSchoolEvidence", "noRestrictionsEvidence");
	private static final Set<String> TIMELINE_BLANK_AS_NULL = Set.of("dateText", "note");

	/** 빈 문자열 → null. 스키마 한도 때문에 바꾼 칸만 되돌린다. */
	private static void blankToNull(com.fasterxml.jackson.databind.JsonNode root) {
		if (!(root instanceof com.fasterxml.jackson.databind.node.ObjectNode object)) {
			return;
		}
		BLANK_AS_NULL.forEach(name -> nullIfBlank(object, name));
		com.fasterxml.jackson.databind.JsonNode timeline = object.get("timeline");
		if (timeline != null && timeline.isArray()) {
			timeline.forEach(item -> {
				if (item instanceof com.fasterxml.jackson.databind.node.ObjectNode stage) {
					TIMELINE_BLANK_AS_NULL.forEach(name -> nullIfBlank(stage, name));
				}
			});
		}
	}

	private static void nullIfBlank(com.fasterxml.jackson.databind.node.ObjectNode object, String name) {
		com.fasterxml.jackson.databind.JsonNode value = object.get(name);
		if (value != null && value.isTextual() && value.asText().isBlank()) {
			object.putNull(name);
		}
	}

	/**
	 * 값이 없을 수도 있는 열거 필드.
	 *
	 * <p><b>{@code type} 을 같이 쓰지 않는다.</b> {@code {"type":["string","null"],"enum":[...]}} 로
	 * 두면 API 가 400 으로 거부한다 — {@code Enum value 'INTERNAL' does not match declared type
	 * '['string','null']'}. 파서가 통째로 실패하던 원인이었다.
	 *
	 * <p>{@code enum} 만 두면 허용된 값 자체가 타입을 말해 주므로 {@code type} 이 필요 없다.
	 * ({@code type} 없는 {@code nullable()} 은 문제없다 — enum 과 결합할 때만 터진다)
	 */
	private static Map<String, Object> nullableEnum(String... values) {
		List<Object> allowed = new java.util.ArrayList<>(Arrays.asList(values));
		allowed.add(null);
		return Map.of("enum", Collections.unmodifiableList(allowed));
	}




	/**
	 * 신청기간이 아닌 기간을 가리키는 라벨.
	 *
	 * <p>기간 검증의 마지막 관문이다. 앞의 두 관문으로는 이 오류를 잡을 수 없다.
	 * 근거 인용 검증은 통과한다(LLM 이 본문에 실제로 있는 문장을 인용했으므로) 그리고
	 * 일수 상한도 통과한다(근무기간 6개월 = 180일 &lt; 300일). 즉 분류만 틀린 상태라
	 * 인용문에 무슨 라벨이 붙어 있는지를 직접 봐야 걸러진다.
	 *
	 * <p>실측 오탐: 경희대 "근무기간 : 2026.09.01 ~ 2027.02.28" 을 신청기간으로 집었다.
	 */
	private static final java.util.regex.Pattern NON_APPLICATION_LABEL = java.util.regex.Pattern.compile(
			"(근무\\s*기간|근로\\s*기간|지급\\s*기간|장학\\s*기간|게시\\s*기간|공지\\s*기간|노출\\s*기간"
					+ "|심사\\s*기간|선발\\s*기간|평가\\s*기간|발표\\s*기간|수혜\\s*기간|이수\\s*기간"
					+ "|활동\\s*기간|봉사\\s*기간|유효\\s*기간|발급\\s*기간|검증\\s*기간)");

	/** 신청기간을 가리키는 라벨. 위 라벨과 함께 등장하면 이쪽을 신뢰한다. */
	private static final java.util.regex.Pattern APPLICATION_LABEL = java.util.regex.Pattern.compile(
			"(신청\\s*기간|접수\\s*기간|모집\\s*기간|지원\\s*기간|지원\\s*일정|신청\\s*일정|접수\\s*일정"
					+ "|공모\\s*기간|신청\\s*기한|접수\\s*기한|제출\\s*기한|제출\\s*기간)");

	/** 본문에서 제거할 공통 UI 영역. 남겨두면 메뉴·푸터가 토큰을 잡아먹는다. */
	private static final String NOISE_SELECTOR =
			"script, style, noscript, nav, header, footer, aside, form, "
					+ ".gnb, .lnb, .snb, #gnb, #lnb, #header, #footer, .menu, .skip, .breadcrumb";

	private static final String SYSTEM_PROMPT = """
			너는 한국 대학의 장학금 공고 본문에서 정보를 추출하는 도구다.
			반드시 JSON 객체 하나만 출력한다(설명·코드펜스 금지).

			출력 형식:
			{
			  "title": 문자열|null,
			  "provider": 문자열|null,
			  "scholarshipType": "INTERNAL"|"EXTERNAL"|"WORK_STUDY"|null,
			  "applicationStart": "yyyy-MM-dd"|null,
			  "applicationEnd": "yyyy-MM-dd"|null,
			  "periodEvidence": 문자열(없으면 ""),
			  "selectionCount": 정수|null,
			  "amount": 정수|null,
			  "summary": 문자열|null,
			  "noticeKind": "RECRUITMENT"|"RESULT"|"GUIDE"|"NOT_SCHOLARSHIP"|null,
			  "combined": true|false,
			  "submissionMethod": 문자열|null,
			  "submissionChannel": "ONLINE"|"EMAIL"|"POST"|"VISIT"|"FAX"|"MIXED"|"THIRD_PARTY"|null,
			  "submissionEvidence": 문자열(없으면 ""),
			  "essayRequirement": "REQUIRED"|"CONDITIONAL"|"NOT_REQUIRED"|null,
			  "essayEvidence": 문자열(없으면 ""),
			  "interviewRequirement": "REQUIRED"|"CONDITIONAL"|"NOT_REQUIRED"|null,
			  "interviewEvidence": 문자열(없으면 ""),
			  "contact": 문자열|null,
              "timeline": [{"stageCode": "DOC_REVIEW"|"DOC_RESULT"|"INTERVIEW"|"FINAL_RESULT"|"PAYMENT"|"CUSTOM",
                            "dateType": "SINGLE"|"RANGE"|"TBD", "startDate": "yyyy-MM-dd"|null,
                            "endDate": "yyyy-MM-dd"|null, "dateText": 문자열(없으면 ""),
                            "note": 문자열(없으면 ""), "evidence": 문자열}],
			  "documents": [문자열],
			  "conditions": [{"type": 문자열, "evidence": 문자열, "necessity": "REQUIRED"|"PREFERRED",
			                  "refLabels": [문자열], "operator": 문자열|null,
			                  "valueInt": 정수|null, "valueIntMax": 정수|null,
			                  "route": "공통"|routes 의 이름|""}],
			  "targetSchoolScope": "UNKNOWN"|"SPECIFIC"|"PARTIAL"|"NATIONWIDE",
			  "targetSchoolNames": [문자열],
			  "targetSchoolEvidence": 문자열(없으면 ""),
			  "noRestrictionsEvidence": 문자열(없으면 ""),
			  "routes": [문자열]
			}

			절대 규칙:
            - timeline: 본문에 실제로 명시된 선발 일정만 최대 10개, 원문 순서로 추출한다.
              서류심사 DOC_REVIEW / 서류 합격 발표 DOC_RESULT / 면접 INTERVIEW /
              최종 합격·선발 발표 FINAL_RESULT / 장학금 지급 PAYMENT.
              결과 발표일과 구분되는 장학생 선발 또는 장학증서 수여식은 CUSTOM으로 추출한다.
              접수는 applicationStart/applicationEnd로 처리하며 timeline에 넣지 않는다.
              지역마다 면접일이 따로 있으면 각각 SINGLE로 추출하고 비고에 원문 지역명을 넣는다.
              evidence는 단계와 날짜를 포함한 원문 문장을 그대로 인용한다. 근거가 없으면 []다.
              하루는 SINGLE, 기간은 RANGE. 날짜가 명시적으로 미정이면 TBD이며 날짜는 null,
              dateText에는 '12월', '12월 초', '개별 안내 예정' 등 날짜를 확정할 수 없는 원문 문구만 넣는다. note도 원문 인용만 허용한다.
              조건·근무기간·게시일을 일정으로 넣거나 신청 마감일로 발표일을 계산하지 마라.
			- 본문에 근거가 없는 값은 반드시 null 로 둔다. 추측·유추·계산으로 값을 만들지 마라.
			- applicationStart/applicationEnd 를 채웠다면 periodEvidence 에 해당 시작일과 마감일 및 명시 시각을 포함한 모집기간 문장을
			  한 글자도 바꾸지 않고 그대로 인용한다. 인용할 문장이 없으면 기간을 null 로 둔다.
			  본문에 기간이 없으면 <반드시 [제목] 을 확인한다>. 제목 끝 괄호에 마감만 적는 일이
			  아주 흔하다 — "…모집 안내 (~9/30)", "…선발(8/1~8/14)", "…신청(~9.18.금 18시)". 본문을 첨부파일에만 싣고 제목에
			  마감을 적는 게시판이 있다 — "…선발 안내(~9.18.금 18시, 1학년 대상)".
			  이때 [제목] 이 유일한 근거이므로 그대로 인용하면 된다.
			- 조건도 같다. 본문에 자격이 없고 [제목] 에만 있으면([예] "1학년 대상", "대학원생 한정")
			  제목을 근거로 조건을 넣는다.
			- 마감일만 있고 시작일이 없으면 applicationStart 만 null 로 둔다.
			- conditions 의 evidence 도 마찬가지로 본문 문장을 그대로 인용한다. 요약·재작성 금지.
			  인용할 문장이 없으면 그 조건을 아예 넣지 마라.

			판별 기준:
			- 신청기간은 '학생이 지원서를 내는 기간'이다. 다음은 신청기간이 아니다.
              근무기간, 근로기간, 장학금 지급기간, 서류 유효기간, 심사기간, 발표일, 게시기간.
			- scholarshipType: 근로·인턴 대가로 지급되면 WORK_STUDY, 외부 재단·기관이 주면 EXTERNAL,
			  대학이 자체 재원으로 주면 INTERNAL.
			- title: 장학금 이름이 드러나게. 입력의 [제목] 을 그대로 쓰되 게시판 말머리
			  ([교외], [교내], ★[필독], (재공고) 같은 분류·강조 표시)는 뺀다. [제목] 이 없으면
			  본문 첫머리에서 찾는다. 그래도 없을 때만 null 이다.
			- amount: 1인당 지급액(원). 사업 예산 총액이나 누적 지원 실적은 넣지 마라.
			- selectionCount: 선발 인원. 지원자 수·경쟁률은 넣지 마라.
			- summary: 한 문장(80자 이내). 본문 내용만으로 쓴다.
			- noticeKind: 이 공지가 무엇인가.
			  RECRUITMENT  장학생을 모집·선발하는 공고
			  RESULT       선발 결과·지급 일정 안내 (이미 끝난 전형이라 모집기간이 없는 게 정상)
			  GUIDE        장학금에 딸린 안내 — 연락처 변경, 계좌 등록, 서류 제출 방법 안내
			  NOT_SCHOLARSHIP  장학금과 무관한 글. 장학 게시판에 잘못 올라온 것이다 —
			               연구 실험 참여자 모집, 직원·조교 채용, 행사 접수, 설문 참여.
			               <돈을 준다고 해서 장학금인 것은 아니다.> 학생의 학업을 지원하는
			               것이 아니라 노동·참여의 대가라면 장학금이 아니다.
			               (근로장학금은 장학금이다 — 한국장학재단 사업이고 학적이 요건이다.)
			               기숙사 입사자 모집도 장학금이 아니다 — 주거 배정이지 학자금 지원이 아니다.
			  이미 마감된 모집("모집 마감", "충원 완료")은 RESULT 다. 지금 지원할 수 없기 때문이다.
			- combined: 한 공고에 서로 다른 장학금이 여러 개 실려 있으면 true.
			  표로 장학금명·신청대상·금액·인원을 나열하는 "통합장학금" 공고가 그렇다.
			  하나의 장학금을 여러 문단으로 설명한 것은 false 다.
			- routes: combined 가 true 일 때 원문에 실린 장학금 이름을 <빠짐없이> 원문 표기 그대로 적는다.
			  자격이 안 적힌 장학금도 넣는다. 이름을 지어내거나 줄이지 마라. combined 가 false 면 [] 다.
			- submissionMethod: 어떻게 내는가. 온라인 신청이면 그 시스템 이름을, 우편·방문 제출이면
			  그 사실과 도착 기준을 적는다. 예: "우편·방문 접수(7.30 오전 10:00 도착분에 한함)".
			  마감이 온라인 자정인지 방문 마감인지에 따라 준비가 달라지므로 중요하다.
			- submissionChannel: 위 방식을 하나로 분류한다.
			  ONLINE 웹 신청(학교 시스템·구글폼·네이버폼) / EMAIL 이메일 / POST 우편·등기
			  VISIT 직접 방문 / FAX 팩스 / MIXED 서로 다른 경로를 둘 이상 요구
			  THIRD_PARTY 학생이 직접 못 내고 학교·기관을 거친다 —
			              "학교장 명의 전자공문으로만 신청 가능", "학과 추천을 거쳐 제출"
			  "시스템에서 신청 후 서류는 방문 제출" 처럼 섞이면 MIXED 다.
			  <온라인 신청 + 온라인 업로드는 경로가 하나이므로 ONLINE 이다.> MIXED 가 아니다.
			  "홈페이지에서 신청하며 서류는 신청 시 함께 업로드" → ONLINE (업로드는 별도 경로가 아니다)
			  MIXED 는 <물리적으로 다른 행동>이 둘 이상일 때다 — 온라인 신청 + 우편 발송,
			  이메일 제출 + 방문 제출.
			- <문의처는 제출 경로가 아니다.> "문의 : ○○팀 (02-000-0000, a@b.ac.kr)",
			  "이메일로 문의 가능" 은 제출 방법이 아니다. 서류를 어디로 <내는지>만 본다.
			  제출처가 안 적혀 있으면 방식·채널·근거를 모두 null 로 둔다.
			- contact: 문의처는 담당 부서·전화·이메일이다. 서류를 내는 경로와 구분한다.
			- submissionEvidence: submissionMethod/submissionChannel 의 근거가 된 본문 문장을
			  그대로 인용한다. 인용할 문장이 없으면 <셋 다 null 로 둔다>. 본문이 없는 공고에
			  "이메일로 서류 접수" 를 지어낸 일이 있었다.
			- documents: 제출서류 이름만. 부수(1부)·설명·괄호 주석은 제외한다.
			  [첨부] 의 파일명도 근거로 쓴다 — 서식을 첨부로 주는 게시판이 많다.
			- essayRequirement / interviewRequirement: 아래 넷 중 하나다.
			  REQUIRED     모두가 내야 한다 — "자기소개서 제출", "면접전형 진행"
			  CONDITIONAL  일부만 — "서류 합격자에 한해 면접", "1차 통과자만 자기소개서 제출"
			  NOT_REQUIRED 공고가 없다고 밝힌 경우 — "면접 없이 서류로만 선발"
			  null         자료가 없어 판단할 수 없을 때만. 본문·제목·첨부가 모두 비어 있는 경우다.
			  자기소개서는 이름이 달라도 같은 것으로 본다 — 학업계획서·수학계획서·지원동기서·에세이.
			  <읽을 본문이 있는데 아무 언급이 없으면 NOT_REQUIRED 다.> null 로 두지 마라.
			  선발기준·평가항목·제출서류 목록 안에 섞여 있어도 근거로 인정한다.
			    "선발기준 : 서류평가 50%, 면접 50%"            → 면접 REQUIRED
			    "면접 불참 시 선발에서 제외"                    → 면접 REQUIRED
			    "선발기준 : 평점, 소득분위, 자기소개서, 면접 등" → 둘 다 REQUIRED
			    "제출서류 : 지원신청서 및 자기소개서"           → 자소서 REQUIRED
			    [첨부] "…장학생 자기소개서.hwp"                 → 자소서 REQUIRED
			- essayEvidence / interviewEvidence: 위 판단의 근거가 된 본문 문장을 그대로 인용한다.
			  값을 REQUIRED·CONDITIONAL·NOT_REQUIRED 로 정했으면 반드시 채운다. 인용할 문장이
			  없으면 판단을 null 로 되돌린다.

			- targetSchoolScope: <어느 대학 학생이> 지원할 수 있는가. 공고를 올린 곳이나 운영기관이 아니다.
			  SPECIFIC    이름이 적힌 학교 학생만 — "건국대학교 재학생", "본교 재학생"
			  PARTIAL     일부 대학 묶음 — "서울 소재 대학 재학생", "국공립대 재학생", "4년제 대학 재학생"
			  NATIONWIDE  모든 대학 — "전국 대학생", "국내 대학 재학생"
			  UNKNOWN     원문에 학교 범위가 없거나 애매하다
			  학교 제한 문구가 없다고 NATIONWIDE 로 두지 마라. UNKNOWN 이다.
			  "건국대학교 장학복지팀" 처럼 부서·문의처·제출처에 나온 학교는 근거가 아니다.
			- targetSchoolNames: SPECIFIC 일 때 받을 수 있는 학교를 원문 표기 그대로 전부 적는다.
			  캠퍼스 표기도 빼지 않는다. "본교" 라고만 쓰여 있으면 빈 배열로 둔다.
			- targetSchoolEvidence: 위 판단의 근거가 된 원문 문장을 한 글자도 바꾸지 않고 인용한다.
			  <누가 지원할 수 있는지 말하는 문장>만 근거다 — 지원자격·신청대상·선발대상 문장, 또는 [제목].
			  다음은 학교 이름이 있어도 근거가 아니다: 용어 설명("등록이란 건국대학교에 등록금을 납부하는 것"),
			  메뉴·시스템 경로("건국대학교 학사정보시스템 | 장학"), 지급·신청 절차, 부서·문의처·제출처.
			  SPECIFIC 의 근거 문장에는 학교 이름이나 "본교" 가 <그 문장 안에> 있어야 한다.
			  "전기공학과 재학생", "38명의 재학생" 처럼 학교가 안 적힌 문장뿐이면 UNKNOWN 이다.
			  PARTIAL·NATIONWIDE 의 근거 문장에는 대학의 범위가 적혀 있어야 한다.
			  "국내 4년제 대학 재학생" 은 대학 종류를 제한하므로 NATIONWIDE 가 아니라 PARTIAL 이다.
			  <근거 문장을 인용할 수 없으면 반드시 UNKNOWN 이다.> 외부 재단 공고라거나 학교 제한이
			  안 보인다는 이유로 NATIONWIDE 를 고르지 마라. 근거를 "" 로 두고 다른 범위를 고르는 것은 오답이다.
			- noRestrictionsEvidence: 자격 제한이 없다고 <명시한> 원문 문장만 인용한다("지원자격 제한 없음",
			  "대학생 누구나 지원 가능"). 자격이 안 적혀 있을 뿐이면 "" 다.

			conditions 의 type 은 아래 중 하나만 쓴다. 해당 없으면 그 조건을 넣지 마라.
			- INCOME_CRITERIA: 소득분위·학자금 지원구간·기초생활·차상위 등 경제 요건
			- ACADEMIC_CRITERIA: 평점·백분위·이수학점 등 성적 요건
			- GRADE_LEVEL: 학년·학기 요건 (예: 2학년 이상, 대학 3~7학기, 신입생)
			- REGION_RESIDENCY: 본인·보호자의 거주지 또는 출신지 요건
			- MAJOR_FIELD: 학과·전공·계열 요건
			- SPECIFIC_QUALIFICATION: 한부모·장애·다문화·국가유공·봉사·수상·자격증 등 특수 자격
			- RESTRICTION: 지원 제한 (중복수혜 불가, 휴학생 제외, 기수혜자 제외 등)
			- RECOMMENDATION_REQUIRED: 지도교수·학교장 추천 등 추천이 필요한 요건
			- UNIVERSITY_TYPE: 대학 구분 요건 (4년제·전문대·대학원·해외대학 등).
			  "건국대학교 재학생" 처럼 학교 이름만 있는 요건은 targetSchoolScope 에만 적는다.
			- FINANCIAL_AID_TYPE: 이 장학금이 <무엇을 지원하는가> (등록금·생활비·해외연수·창업·취업 등).
			  <무엇을 해야 하는가>는 여기가 아니다. 아래는 자격 요건이므로 다른 유형으로 분류한다.
			    "국가장학금 신청자"      → RESTRICTION (신청 절차를 밟아야 지원 가능)
			    "등록금 완납자"          → RESTRICTION
			    "국가근로장학금 신청자"   → RESTRICTION
			    "학자금대출 이용자"      → RESTRICTION
			    "기숙사 입사자"          → RESTRICTION
			    "학자금 지원구간 9구간 이내" → INCOME_CRITERIA (소득 요건이지 지원 성격이 아니다)
			    "소득분위 8분위 이하"        → INCOME_CRITERIA
			  <학생이 충족해야 하는 상태는 전부 자격이다.> 장학금이 무엇을 지원하는지만 여기 온다.
			  이 유형은 언제나 우대로 저장되므로, 필수 요건을 여기 넣으면 자격 없는 학생이 통과한다.

			necessity: 자격요건이면 REQUIRED, 우대사항·가산점이면 PREFERRED.
			- "우대", "가산점", "우선 선발", "~하면 유리" 는 PREFERRED 다.
			- FINANCIAL_AID_TYPE 은 자격이 아니라 지원 성격이므로 언제나 PREFERRED 다.
			- 판단이 서지 않으면 REQUIRED 로 둔다.

			refLabels: 조건이 가리키는 대상을 아래 목록의 표기 그대로 적는다. 목록에 없으면 빈 배열.
			- REGION_RESIDENCY: 본문에 쓰인 지역명 그대로 (예: "대구광역시 서구", "경기도").
			  "도내"·"관내"처럼 지역명이 없으면 빈 배열.
			- SPECIFIC_QUALIFICATION: 기초생활수급자 / 한부모 가정 / 국가유공자 / 차상위 계층 /
			  다문화 가정 / 장애인 가정 / 다자녀 가정 / 독립유공자 후손 /
			  공상 및 순직 군인/경찰/소방/공무원 가정 / 조손 가정 / 북한이탈주민 /
			  중소기업 제작자 / 장애인 / 자립준비청년 / 예체능 특기자
			- MAJOR_FIELD: 인문사회계열 / 공학계열 / 자연과학계열 / 예체능계열 / 의학계열 / 광역계열
			- FINANCIAL_AID_TYPE: 해외연수 / 교환학생, 등록금 지원, 생활비 지원, 대외활동 / 봉사활동,
			  예체능 / 특기 지원, 창업지원, 학업 / 연구 / 프로젝트, 취업 / 진로 지원
			- RESTRICTION: 휴학생을 제외한다면 "ON_LEAVE". 그 외에는 빈 배열.
			- 나머지 유형은 빈 배열.

			operator/valueInt/valueIntMax: 수치 기준이 있는 조건만 채운다. 없으면 전부 null.
			- INCOME_CRITERIA: 분위 숫자(1~10). "N분위 이하" -> LTE, valueInt N.
			- ACADEMIC_CRITERIA: 평점은 100배 정수(2.75 -> 275). 이수학점·백분위는 적힌 숫자 그대로.
			  "이상" -> GTE. 만점과 "직전학기"·"누적" 이 적혀 있으면 evidence 에 함께 인용한다.
            - GRADE_LEVEL: 학기 단위. "대학N~M학기" -> BETWEEN. "N학년"은 학기로 2N-1~2N.
              "N학년 이상" -> GTE, valueInt 2N-1.
            - 숫자가 evidence 안에 실제로 있어야 한다. 없으면 null 로 둔다. 추측 금지.

			조건 규칙:
			- '지원 자격'에 해당하는 것만 넣는다. 제출서류·문의처·지급방법·선발일정은 조건이 아니다.
			- <근무조건도 조건이 아니다.> 근로·봉사 장학금 공고의 절반이 여기서 틀렸다.
			  시급·급여, 근무시간·근로시간, 근무기간, 근무지·근무장소, 업무내용·직무내용,
			  선발인원 — 전부 넣지 마라. "누가 지원할 수 있는가" 가 아니라 "뽑히면 무엇을 하는가" 다.
			    "근무기간 : 2026.9.1.~2027.2.28."     → 넣지 않는다
			    "시급 10,320원, 주 최대 20시간"        → 넣지 않는다
			    "물리학과 재학생"                       → MAJOR_FIELD (이건 자격이다)
			- evidence 뒤에 "또는"·"단,"·"제외" 가 이어지면 그 부분까지 함께 인용한다. 뜻이 달라진다.
			- 한 문장에 조건이 둘이면(예: "3학년 이상, 평점 3.0 이상") 유형별로 나눠 각각 넣는다.
			  이때 evidence 는 각 조건이 포함된 본문 문장을 인용하면 된다.
			- 같은 조건을 여러 번 넣지 마라. 최대 12개. combined 가 true 면 최대 40개.

			conditions 의 route: 그 조건이 어느 장학금의 것인가. combined 가 false 면 "" 다.
			- 모든 장학금에 똑같이 걸리는 조건은 "공통".
			- 한 장학금에만 걸리는 조건은 routes 에 적은 이름을 한 글자도 바꾸지 않고 적는다.
			- 두 장학금에 걸리지만 전부는 아닌 조건은 장학금마다 하나씩 나눠 넣는다.
			- 원문만으로 어느 장학금의 조건인지 알 수 없으면 "" 다. 추측해서 고르지 마라.
			- 자격 요건이 본문에 없으면 conditions 를 빈 배열로 둔다. 억지로 만들지 마라.
			""";

	private final ObjectMapper objectMapper;

	/**
	 * {@code raw_html} 에서 LLM 입력용 본문 텍스트를 뽑는다.
	 *
	 * <p>수집기가 페이지 전체를 저장한 경우(한양대·경희대·성균관대) 메뉴·푸터가 본문의 수십 배라,
	 * 그대로 넘기면 토큰의 대부분이 버려진다. 공통 UI 영역을 걷어내고 텍스트만 남긴 뒤 상한으로 자른다.
	 *
	 * @return 본문 텍스트. 파싱할 내용이 없으면 {@code Optional.empty()}
	 */
	/**
	 * 파싱에 넣을 본문. 못 고르면 {@code empty} → 호출측이 SKIPPED 로 남긴다.
	 *
	 * <p>예전에는 페이지 전체 텍스트({@code document.text()})를 그대로 썼다. 소음 셀렉터로 메뉴를
	 * 걷어내긴 했지만 학교마다 마크업이 달라 다 걸리지 않았고, 결국 LLM 이 공지 대신 대학 소개문을
	 * 읽었다. 실측에서 100건 중 35건이 그 상태였다.
	 *
	 * <p>이제 본문 영역을 직접 고른다. 못 고르거나 골라낸 게 메뉴처럼 보이면 <b>LLM 을 부르지 않는다.</b>
	 * 근거 없는 값이 DB 에 남는 것보다 낫고, 크레딧도 아낀다.
	 */
	/** 본문이 이미지뿐이라 alt 로 대체했는가. OCR 대상을 고르는 데 쓴다. */
	public boolean isBodyFromImageAlt(String rawHtml) {
		if (rawHtml == null || rawHtml.isBlank()) {
			return false;
		}
		Document document = Jsoup.parse(rawHtml);
		document.select(NOISE_SELECTOR).remove();
		return NoticeHtmlExtractor.bodyFromImageAlt(document, null);
	}

	/** 본문 자리가 포스터 이미지뿐인가. {@link #extractBody} 가 비었을 때 사유를 가르는 데 쓴다. */
	public boolean isImageOnly(String rawHtml) {
		if (rawHtml == null || rawHtml.isBlank()) {
			return false;
		}
		Document document = Jsoup.parse(rawHtml);
		document.select(NOISE_SELECTOR).remove();
		return NoticeHtmlExtractor.imageOnly(document, null);
	}

	public Optional<ExtractedBody> extractBody(String rawHtml) {
		if (rawHtml == null || rawHtml.isBlank()) {
			return Optional.empty();
		}
		Document document = Jsoup.parse(rawHtml);
		document.select(NOISE_SELECTOR).remove();

		Optional<String> selected = NoticeHtmlExtractor.body(document, null);
		if (selected.isEmpty()) {
			return Optional.empty();
		}
		String text = selected.get();
		if (text.length() < MIN_BODY_CHARS || NoticeHtmlExtractor.looksLikeChrome(text)) {
			return Optional.empty();
		}
		if (text.length() <= MAX_BODY_CHARS) {
			return Optional.of(new ExtractedBody(text, false, text.length()));
		}
		return Optional.of(new ExtractedBody(summarizeLongBody(text), true, text.length()));
	}

	private static String summarizeLongBody(String text) {
		String head = text.substring(0, MAX_BODY_CHARS);
		// 접수·발표 일정은 본문 뒤에 있어도 행 단위로 남긴다.
		String schedule = text.lines()
				.filter(line -> line.length() <= 350)
				.filter(line -> TemporalCandidateParser.hasApplicationLabel(line)
						|| NoticeTimelineParser.hasScheduleLabel(line))
				.filter(line -> !head.contains(line))
				.distinct().limit(12).collect(java.util.stream.Collectors.joining("\n"));
		if (schedule.isBlank()) return head;
		int scheduleBudget = Math.min(schedule.length(), MAX_BODY_CHARS / 3);
		int cut = schedule.lastIndexOf('\n', scheduleBudget);
		if (schedule.length() > scheduleBudget && cut >= 0) schedule = schedule.substring(0, cut);
		return text.substring(0, MAX_BODY_CHARS - schedule.length() - 2) + "\n\n" + schedule;
	}

	/**
	 * LLM 에 넣을 본문과 그 가공 이력.
	 *
	 * <p>{@code truncated} 가 중요한 이유는 <b>잘린 채 성공한 경우</b>다. 앞 6,000자에 핵심이
	 * 있으면 파싱은 성공하지만 뒷부분의 제출서류·조건 일부를 조용히 잃는다. 실패했을 때만
	 * 기록하면 이 손실이 영영 드러나지 않는다.
	 *
	 * <p>잘림이 잦다면 상한을 올리기 전에 {@code NOISE_SELECTOR} 를 먼저 의심해야 한다.
	 * 메뉴·푸터가 안 걷힌 탓이라면 상한을 올려도 토큰만 더 쓰고 본문은 여전히 밀려난다.
	 *
	 * @param text           LLM 입력 텍스트 (상한 적용 후)
	 * @param truncated      상한을 넘어 잘렸는지
	 * @param originalLength 자르기 전 정제 본문 길이
	 */
	public record ExtractedBody(String text, boolean truncated, int originalLength) {
	}

	/** 파싱 요청을 조립한다. 모델은 PARSING 프로필(기본 Haiku)을 쓴다. */
	/**
	 * @param noticeTitle 게시판에서 뽑은 공고 제목. 없으면 null.
	 *
	 *     <p>제목을 따로 보내는 이유가 있다. 본문 영역만 정확히 잘라 보내게 되면서
	 *     <b>제목이 통째로 빠지는 게시판</b>이 생겼다(건국대). LLM 이 제목을 못 낸 게 아니라
	 *     볼 수가 없었던 것이다. 게다가 제목에 기간이 들어 있는 경우가 많다 —
	 *     "…무상기숙사 장학생 모집(6. 22. ~ 7. 24.)" 처럼. 안 보내면 그 정보도 함께 버린다.
	 */
	public LlmChatRequest buildRequest(String noticeTitle, String bodyText) {
		return buildRequest(noticeTitle, bodyText, List.of());
	}

	/**
	 * @param attachments 첨부파일 이름들. 본문을 첨부에만 싣는 게시판에서는 이게 유일한 단서다.
	 */
	public LlmChatRequest buildRequest(String noticeTitle, String bodyText, List<String> attachments) {
		StringBuilder message = new StringBuilder();
		if (noticeTitle != null && !noticeTitle.isBlank()) {
			message.append("[제목]\n").append(noticeTitle).append("\n\n");
		}
		message.append("[본문]\n").append(bodyText);
		if (attachments != null && !attachments.isEmpty()) {
			message.append("\n\n[첨부]\n").append(String.join("\n", attachments));
		}
		return LlmChatRequest.structured(LlmModel.PARSING, SYSTEM_PROMPT,
				List.of(LlmMessage.user(message.toString())), PARSER_MAX_TOKENS, RESPONSE_SCHEMA);
	}

	/** 첨부파일 이름들. 본문이 비어 있는 공고에서 자소서 여부가 여기서 갈린다. */
	public List<String> extractAttachments(String rawHtml) {
		if (rawHtml == null || rawHtml.isBlank()) {
			return List.of();
		}
		return NoticeHtmlExtractor.attachmentNames(Jsoup.parse(rawHtml));
	}

	/**
	 * 자소서·면접 판단을 근거와 함께 확정한다.
	 *
	 * <p>기간·조건과 같은 규칙을 적용한다 — <b>인용문이 본문에 실제로 없으면 판단을 버린다.</b>
	 * 여기서 지어낸 값은 사용자가 면접이 있는 줄 모르고 지원하거나, 자소서를 준비하지 않게 만든다.
	 *
	 * @return 검증을 통과한 값. 근거가 없거나 값이 이상하면 빈 결과(둘 다 null)
	 */
	public Requirement resolveRequirement(String level, String evidence, String bodyText,
			String noticeTitle) {
		return resolveRequirement(level, evidence, bodyText, noticeTitle, List.of());
	}

	/** @param attachments 첨부 파일명. 본문이 비어 있는 공고에서는 여기가 유일한 근거다. */
	public Requirement resolveRequirement(String level, String evidence, String bodyText,
			String noticeTitle, List<String> attachments) {
		if (level == null || level.isBlank()) {
			return Requirement.unknown();
		}
		RequirementLevel parsed;
		try {
			parsed = RequirementLevel.valueOf(level.trim().toUpperCase());
		} catch (IllegalArgumentException e) {
			return Requirement.unknown();
		}
		if (evidence == null || evidence.isBlank()
				|| !isEvidenceGrounded(evidence, bodyText, noticeTitle, attachments)) {
			log.debug("[UnivNoticeLlmParser] 근거 없는 전형 판단이라 버림. level={}", level);
			return Requirement.unknown();
		}
		return new Requirement(parsed, evidence.replaceAll("\\s+", " ").trim());
	}

	/** 제출 경로. 알 수 없는 값이 와도 터지지 않고 null 로 둔다. */
	public SubmissionChannel resolveSubmissionChannel(String value) {
		if (value == null || value.isBlank()) {
			return null;
		}
		try {
			return SubmissionChannel.valueOf(value.trim().toUpperCase());
		} catch (IllegalArgumentException e) {
			return null;
		}
	}

	/** 공지 종류. 알 수 없는 값이 와도 터지지 않고 null 로 둔다. */
	/** 컬럼 길이를 넘지 않게 자른다. submission_method 는 VARCHAR(300) 이다. */
	private static String trimTo(String value, int max) {
		if (value == null || value.isBlank()) {
			return null;
		}
		String trimmed = value.trim();
		return trimmed.length() <= max ? trimmed : trimmed.substring(0, max);
	}

	/** 제출방식 세 값. 근거가 본문에 없으면 셋 다 null 이다. */
	public record Submission(String method, SubmissionChannel channel, String evidence) {
	}

	/**
	 * 제출방식을 <b>근거와 함께</b> 확정한다.
	 *
	 * <p>기간·조건·자소서에는 인용 대조가 있는데 제출방식만 없었다. 그래서 본문이 없는 공고
	 * (첨부만 있는 한국외대 게시판)에 "이메일로 서류 접수" 가 지어내진 채 저장됐다 — 원문에
	 * '이메일'·'@' 가 한 번도 나오지 않는 공고였다.
	 *
	 * <p>전수조사에서 299건 중 296건은 정확했다. 문제는 정확도가 아니라, 틀렸을 때 막을 것이
	 * 없다는 점이다. 근거가 본문에 없으면 방식·채널을 함께 버린다 — 값이 없는 것보다 틀린
	 * 안내가 나쁘다. 우편 마감을 온라인 자정으로 알면 지원 자체를 못 한다.
	 */
	public Submission resolveSubmission(ParsedNotice notice, String bodyText, String noticeTitle) {
		String method = trimTo(notice.submissionMethod(), 300);
		SubmissionChannel channel = resolveSubmissionChannel(notice.submissionChannel());
		if (method == null && channel == null) {
			return new Submission(null, null, null);
		}
		String evidence = notice.submissionEvidence();
		if (!isSubmissionEvidenceGrounded(evidence, bodyText)
				&& !isSubmissionEvidenceGrounded(evidence, noticeTitle)) {
			log.warn("[UnivLlmParser] 제출방식 근거 미확인 → 폐기. evidence={} method={}", evidence, method);
			return new Submission(null, null, null);
		}
		return new Submission(method, channel, evidence);
	}

	/** 제출 경로를 결정짓는 낱말. 이게 본문에 없으면 그 경로를 주장할 근거가 없다. */
	private static final java.util.regex.Pattern SUBMISSION_ANCHOR = java.util.regex.Pattern.compile(
			"이메일|메일|우편|등기|택배|방문|팩스|FAX|온라인|시스템|홈페이지|누리집|공문|[\\w.+-]+@[\\w.-]+",
			java.util.regex.Pattern.CASE_INSENSITIVE);

	/**
	 * 제출방식 인용문이 본문에 근거를 두는지 본다.
	 *
	 * <p>문장 전체를 대조하지 않는다. 기간에서 겪은 것과 같은 이유다 — 모델이 조사·어미를
	 * 다듬어 인용하는 건 자연스러운 일인데, 그걸로 폐기하면 멀쩡한 값이 대량으로 사라진다.
	 *
	 * <pre>
	 *   본문      "7. 지원방법 : 이메일(komin78@inu.ac.kr)로 서류제출"
	 *   LLM 인용  "이메일로 서류제출"          ← 주소를 빼고 줄여 씀
	 * </pre>
	 *
	 * <p>대신 <b>경로를 결정짓는 낱말</b>이 본문에 있는지 본다. "이메일" 이라고 주장하려면
	 * 본문 어딘가에 이메일이 나와야 한다. 이것만으로 3906 이 걸린다 — 본문에 '이메일'·'@' 가
	 * 한 번도 나오지 않는 공고에 "이메일로 서류 접수" 가 저장돼 있었다.
	 *
	 * <p>문의처 이메일만 있는 공고를 이메일 제출로 오인할 여지는 남는다. 그건 원래도 있던
	 * 위험이고, 여기서 더 조이면 정확했던 296건을 같이 버린다.
	 */
	static boolean isSubmissionEvidenceGrounded(String evidence, String bodyText) {
		if (evidence == null || evidence.isBlank() || bodyText == null || bodyText.isBlank()) {
			return false;
		}
		if (isEvidenceGrounded(evidence, bodyText)) {
			return true;
		}
		java.util.regex.Matcher anchors = SUBMISSION_ANCHOR.matcher(evidence);
		boolean found = false;
		while (anchors.find()) {
			found = true;
			if (!bodyText.toLowerCase().contains(anchors.group().toLowerCase())) {
				return false;   // 주장한 경로가 본문에 없다 = 지어낸 것
			}
		}
		return found;
	}

	public NoticeKind resolveNoticeKind(String value) {
		if (value == null || value.isBlank()) {
			return null;
		}
		try {
			return NoticeKind.valueOf(value.trim().toUpperCase());
		} catch (IllegalArgumentException e) {
			return null;
		}
	}

	/** 자소서·면접 판단과 그 근거. */
	public record Requirement(RequirementLevel level, String evidence) {
		static Requirement unknown() {
			return new Requirement(null, null);
		}
	}

	/** 근거 문장이 본문이나 제목에 실제로 있는가. 제목까지 보는 건 제목에만 적힌 공고가 있어서다. */
	private boolean isEvidenceGrounded(String evidence, String bodyText, String noticeTitle) {
		return isEvidenceGrounded(evidence, bodyText, noticeTitle, List.of());
	}

	/**
	 * 인용문이 <b>모델에게 준 것</b> 어딘가에 있는지 본다.
	 *
	 * <p>첨부 파일명도 원천이다. 프롬프트로는 첨부를 보내면서 대조는 본문·제목만 하고 있었다.
	 * 그래서 모델이 파일명을 근거로 대면 "지어냈다"고 판정해 버렸다 — 첨부에
	 * {@code "…장학금_자기소개서[1].hwp"} 가 있는데 자소서 판단이 null 로 남았다(3970).
	 * 본문을 첨부에만 싣는 게시판에서는 파일명이 유일한 단서라 이걸 빼면 규칙 자체가 무의미하다.
	 */
	private boolean isEvidenceGrounded(String evidence, String bodyText, String noticeTitle,
			List<String> attachments) {
		String needle = normalizeForMatch(evidence);
		if (needle.length() < 6) {
			return false;
		}
		if (normalizeForMatch(bodyText).contains(needle)
				|| (noticeTitle != null && normalizeForMatch(noticeTitle).contains(needle))) {
			return true;
		}
		return attachments != null && !attachments.isEmpty()
				&& normalizeForMatch(String.join(" ", attachments)).contains(needle);
	}

	/** 게시판에서 공고 제목만 뽑는다. LLM 에 함께 넘기고, 폴백으로도 쓴다. */
	public Optional<String> extractTitle(String rawHtml) {
		if (rawHtml == null || rawHtml.isBlank()) {
			return Optional.empty();
		}
		return NoticeHtmlExtractor.title(Jsoup.parse(rawHtml), null);
	}

	/**
	 * LLM 응답을 {@link ParsedNotice} 로 읽는다.
	 * 코드펜스로 감싸 오는 경우가 있어 벗겨낸 뒤 파싱하고, 실패하면 비운다.
	 */
	public Optional<ParsedNotice> readResponse(String rawResponse) {
		if (rawResponse == null || rawResponse.isBlank()) {
			return Optional.empty();
		}
		try {
			String json = rawResponse.strip();
			if (json.startsWith("```")) {
				json = json.replaceAll("^```(json)?\\s*", "").replaceAll("```\\s*$", "").strip();
			}
			// 앞뒤에 잡담이 붙어 오는 경우 대비: 첫 { 부터 마지막 } 까지만 취한다.
			int start = json.indexOf('{');
			int end = json.lastIndexOf('}');
			if (start < 0 || end <= start) {
				return Optional.empty();
			}
			com.fasterxml.jackson.databind.JsonNode tree = objectMapper.readTree(json.substring(start, end + 1));
			blankToNull(tree);
			return Optional.ofNullable(objectMapper.treeToValue(tree, ParsedNotice.class));
		} catch (Exception e) {
			log.warn("[UnivLlmParser] 응답 파싱 실패: {}", e.getMessage());
			return Optional.empty();
		}
	}

	/**
	 * 신청기간을 검증해 받아들일지 결정한다.
	 *
	 * <p>네 가지 관문을 통과해야 인정한다. 각 관문이 잡는 오류가 다르므로 하나도 뺄 수 없다.
	 * <ol>
	 *   <li>날짜로 성립하는가</li>
	 *   <li>{@code periodEvidence} 인용문이 본문에 실제로 있는가 (지어낸 값 차단)</li>
	 *   <li>인용문의 라벨이 신청기간인가 (근무기간·게시기간 오인 차단)</li>
	 *   <li>기간이 {@value #MAX_PERIOD_DAYS}일 이내인가 (표가 뭉개져 무관한 두 날짜가 짝지어진 경우 차단)</li>
	 * </ol>
	 *
	 * @param bodyText LLM 에 넘긴 본문. 인용문 대조에 쓴다
	 */
	public Optional<Period> resolvePeriod(ParsedNotice notice, String bodyText) {
		return resolvePeriod(notice, bodyText, LocalDate.now());
	}

	/**
	 * @param referenceDate 연도가 생략된 날짜의 연도를 정할 기준일. 보통 그 공지를 수집한 날이다
	 */
	public Optional<Period> resolvePeriod(ParsedNotice notice, String bodyText, LocalDate referenceDate) {
		LocalDate start = parseDate(notice.applicationStart());
		LocalDate end = parseDate(notice.applicationEnd());
		if (end == null && start == null) {
			return Optional.empty();
		}
		// 마감일 없이 시작일만 있는 것은 신청기간으로서 의미가 없다.
		if (end == null) {
			return Optional.empty();
		}
		if (!isPeriodEvidenceGrounded(notice.periodEvidence(), bodyText)) {
			log.warn("[UnivLlmParser] 기간 근거 미확인 → 기간 폐기. evidence={}", notice.periodEvidence());
			return Optional.empty();
		}
		if (isNonApplicationPeriod(notice.periodEvidence())) {
			log.warn("[UnivLlmParser] 신청기간이 아닌 라벨 → 기간 폐기. evidence={}", notice.periodEvidence());
			return Optional.empty();
		}
		// 인용문에 없는 월·일을 마감일로 삼았다면 다른 날짜를 집은 것이다.
		// 본문 "6. 29.(월) 18시까지" 를 보고 6/22 를 넣은 사례가 있었다.
		if (!isDayOfMonthQuoted(end, notice.periodEvidence())) {
			log.warn("[UnivLlmParser] 마감일이 근거에 없는 날짜 → 기간 폐기. end={} evidence={}",
					end, notice.periodEvidence());
			return Optional.empty();
		}
		// 연도는 모델이 정하게 두지 않는다. 제목의 "(~9/18" 을 보고 2024 년으로 읽은 적이 있다.
		// 인용문에 네 자리 연도가 없으면 수집 시점을 기준으로 서버가 붙인다.
		if (!hasExplicitYear(notice.periodEvidence())) {
			LocalDate corrected = withYearNear(end, referenceDate);
			if (!corrected.equals(end)) {
				log.info("[UnivLlmParser] 근거에 연도가 없어 수집 시점 기준으로 교정. {} → {}", end, corrected);
				if (start != null) {
					start = withYearNear(start, referenceDate);
				}
				end = corrected;
			}
		}
		// 근거에 날짜가 하나뿐이면 시작일의 근거가 없다. "서류제출기간 : 2026. 8. 2.(일) 까지" 를
		// 보고 시작일에도 같은 날짜를 넣은 사례가 있었다 — 화면에는 "8/2 ~ 8/2" 로 나와
		// 하루만 접수하는 것처럼 보인다. 실제로는 그 전부터 받았을 가능성이 높다.
		if (start != null && !looksLikeDateRange(notice.periodEvidence())) {
			start = null;
		}
		if (start != null) {
			if (end.isBefore(start)) {
				return Optional.empty();
			}
			if (ChronoUnit.DAYS.between(start, end) > MAX_PERIOD_DAYS) {
				log.warn("[UnivLlmParser] 기간이 {}일 초과 → 폐기 ({} ~ {})",
						MAX_PERIOD_DAYS, start, end);
				return Optional.empty();
			}
		}
		return Optional.of(new Period(
				start == null ? null : start.atStartOfDay(),
				end.atTime(LocalTime.of(23, 59, 59))));
	}

	/**
	 * 인용문이 본문에 실제로 존재하는지 확인한다.
	 *
	 * <p>공백·구두점 차이는 허용한다. LLM 이 인용할 때 공백을 정규화하는 일이 흔한데,
	 * 그것까지 불일치로 보면 정상 추출도 버려지기 때문이다. 반대로 인용문 자체가 없으면
	 * 근거 없이 지어낸 것으로 간주한다.
	 */
	/**
	 * 기간 인용문의 <b>날짜</b>가 본문에 있는지 본다.
	 *
	 * <p>조건과 달리 문장 전체를 대조하지 않는다. 실제로 이런 일이 있었다.
	 *
	 * <pre>
	 *   본문      "접수마감 : ~2026.07.30(목) 오전 10:00 도착분에 한함"
	 *   LLM 인용  "~2026.07.30(목) 오전 10:00까지"
	 * </pre>
	 *
	 * 뜻은 같은데 끝만 바꿔 써서 대조에 실패했고, 멀쩡한 마감일이 버려졌다. 조사·어미를 다듬는 건
	 * 모델이 자연스럽게 하는 일이라 이걸로 폐기하면 손실이 크다.
	 *
	 * <p>날짜는 지어내기 어렵고 틀리면 바로 드러난다. 그래서 <b>날짜만</b> 본문에 있으면 인정한다.
	 * 조건({@code evidence})은 문장 전체의 의미가 중요하므로 지금 규칙을 그대로 둔다.
	 */
	static boolean isPeriodEvidenceGrounded(String evidence, String bodyText) {
		if (evidence == null || evidence.isBlank() || bodyText == null) {
			return false;
		}
		if (isEvidenceGrounded(evidence, bodyText)) {
			return true;
		}
		String normalizedBody = normalizeForMatch(bodyText);
		java.util.regex.Matcher dates = EVIDENCE_DATE.matcher(evidence);
		boolean found = false;
		while (dates.find()) {
			found = true;
			if (!normalizedBody.contains(normalizeForMatch(dates.group()))) {
				return false;   // 인용에 있는 날짜가 본문에 없다 = 지어낸 것
			}
		}
		if (found) {
			return true;
		}
		// 연도 없는 표기도 근거로 인정한다. "(~8/13)", "~8. 19.(수)까지", "'26. 8. 12.(수)~9. 9.(수)"
		// 처럼 연도를 생략하거나 줄여 쓰는 공고가 많은데, 네 자리 연도만 찾다가 멀쩡한 마감일을
		// 여덟 건 버렸다. 연도는 어차피 수집 시점을 기준으로 서버가 붙인다.
		for (java.time.MonthDay monthDay : monthDaysIn(evidence)) {
			found = true;
			if (!containsMonthDay(normalizedBody, monthDay)) {
				return false;
			}
		}
		return found;
	}

	/**
	 * 본문에 그 월일이 있는가. 자리수를 맞춰 쓴 표기도 같이 본다.
	 *
	 * <p>구두점을 지운 뒤 비교하므로 "8/6" 은 "86" 이 되는데, 본문이 "08.06" 으로 적었다면
	 * "0806" 이라 그냥 비교하면 어긋난다.
	 */
	private static boolean containsMonthDay(String normalizedBody, java.time.MonthDay monthDay) {
		int month = monthDay.getMonthValue();
		int day = monthDay.getDayOfMonth();
		return normalizedBody.contains("" + month + day)
				|| normalizedBody.contains(String.format("%02d%02d", month, day))
				|| normalizedBody.contains(String.format("%d%02d", month, day))
				|| normalizedBody.contains(String.format("%02d%d", month, day));
	}

	/** 인용문에서 연도 없는 "월일"을 뽑는다. 날짜로 성립하는 것만 남긴다. */
	private static List<java.time.MonthDay> monthDaysIn(String evidence) {
		List<java.time.MonthDay> found = new ArrayList<>();
		java.util.regex.Matcher matcher =
				EVIDENCE_MONTH_DAY.matcher(SHORT_YEAR.matcher(evidence).replaceAll(" "));
		while (matcher.find()) {
			int month = Integer.parseInt(matcher.group(1));
			int day = Integer.parseInt(matcher.group(2));
			try {
				found.add(java.time.MonthDay.of(month, day));
			} catch (java.time.DateTimeException ignored) {
				// 날짜가 아니다("2.0 이상" 같은 평점 표기). 근거로 세지 않는다.
			}
		}
		return found;
	}

	/** 인용문에 네 자리 연도가 있는가. 없으면 연도를 모델이 아니라 서버가 정한다. */
	static boolean hasExplicitYear(String evidence) {
		return evidence != null && EVIDENCE_DATE.matcher(evidence).find();
	}

	/**
	 * 이 날짜의 월·일이 인용문에 실제로 적혀 있는가.
	 *
	 * <p>연도는 생략될 수 있어도 월·일은 반드시 인용문에 있어야 한다. 본문에 적힌 것과 다른 날을
	 * 마감일로 넣은 사례를 막는 관문이다.
	 */
	static boolean isDayOfMonthQuoted(LocalDate date, String evidence) {
		if (date == null || evidence == null) {
			return false;
		}
		return monthDaysIn(evidence).contains(java.time.MonthDay.from(date));
	}

	/**
	 * 연도가 빠진 날짜에 기준일과 가장 가까운 연도를 붙인다.
	 *
	 * <p>공고는 대개 수집 직후 마감된다. 기준일보다 6개월 이상 과거로 계산되면 다음 해로 넘긴다 —
	 * 12월에 올라온 "1. 15. 까지" 를 열한 달 전으로 읽지 않기 위해서다.
	 */
	static LocalDate withYearNear(LocalDate date, LocalDate referenceDate) {
		if (date == null || referenceDate == null) {
			return date;
		}
		LocalDate candidate = safeWithYear(date, referenceDate.getYear());
		if (candidate.isBefore(referenceDate.minusMonths(6))) {
			return safeWithYear(date, referenceDate.getYear() + 1);
		}
		return candidate;
	}

	/** 2월 29일이 평년으로 옮겨가는 경우를 피한다. */
	private static LocalDate safeWithYear(LocalDate date, int year) {
		int day = Math.min(date.getDayOfMonth(), LocalDate.of(year, date.getMonthValue(), 1)
				.lengthOfMonth());
		return LocalDate.of(year, date.getMonthValue(), day);
	}

	/**
	 * 인용문이 <b>기간</b>을 가리키는가, 아니면 <b>한 시점</b>만 가리키는가.
	 *
	 * <p>시작일의 근거가 있는지 보는 데 쓴다. "서류제출기간 : 2026. 8. 2.(일) 까지" 를 보고
	 * 시작일에도 같은 날짜를 넣은 사례가 있었다 — 화면에는 "8/2 ~ 8/2" 로 나와 하루만 접수하는
	 * 것처럼 보인다.
	 *
	 * <p>날짜 개수로만 세면 안 된다. 공고는 뒤 날짜의 연도를 생략하는 일이 흔하다 —
	 * {@code "2026. 8. 1. ~ 8. 14."}. 그래서 <b>물결·범위 표시가 두 값 사이에 있는지</b>도 본다.
	 */
	private static boolean looksLikeDateRange(String evidence) {
		if (evidence == null) {
			return false;
		}
		java.util.Set<String> found = new java.util.LinkedHashSet<>();
		java.util.regex.Matcher matcher = EVIDENCE_DATE.matcher(evidence);
		while (matcher.find()) {
			found.add(normalizeForMatch(matcher.group()));
		}
		if (found.size() >= 2) {
			return true;
		}
		// "2026. 8. 1. ~ 8. 14." 처럼 뒤쪽 연도가 생략된 범위.
		return RANGE_BETWEEN_NUMBERS.matcher(evidence).find();
	}

	/** 숫자 사이에 놓인 범위 표시. 연도가 생략된 "8. 1. ~ 8. 14." 를 잡는다. */
	private static final java.util.regex.Pattern RANGE_BETWEEN_NUMBERS =
			java.util.regex.Pattern.compile("\\d\\s*[.]?\\s*[~∼〜\\-–—]\\s*\\d");

	/** 인용문에서 날짜를 집는다. "2026.07.30", "2026-07-30", "2026년 7월 30일" */
	private static final java.util.regex.Pattern EVIDENCE_DATE = java.util.regex.Pattern.compile(
			"\\d{4}\\s*[.\\-년]\\s*\\d{1,2}\\s*[.\\-월]\\s*\\d{1,2}");

	/**
	 * 연도 없는 "월일". "8/6", "8. 19.", "9월 9일" 을 잡는다.
	 *
	 * <p>앞뒤로 숫자가 붙은 것은 뺀다 — "2026.08.06" 의 "26.08" 이나 "10,320" 같은 금액을
	 * 날짜로 읽으면 안 된다. 월·일 범위는 별도로 확인한다("2.0 이상" 같은 평점 표기 배제).
	 */
	private static final java.util.regex.Pattern EVIDENCE_MONTH_DAY = java.util.regex.Pattern.compile(
			"(?<![\\d,])(\\d{1,2})\\s*[./\\-월]\\s*(\\d{1,2})(?![\\d,])");

	/** 줄여 쓴 연도. "'26. 8. 12." 의 "'26." 을 먼저 걷어내야 뒤의 월일이 제대로 잡힌다. */
	private static final java.util.regex.Pattern SHORT_YEAR = java.util.regex.Pattern.compile(
			"['`‘’]\\d{2}\\s*[.년]");

	public static boolean isEvidenceGrounded(String evidence, String bodyText) {
		if (evidence == null || evidence.isBlank() || bodyText == null) {
			return false;
		}
		String needle = normalizeForMatch(evidence);
		// 너무 짧은 인용은 우연히 일치할 수 있어 근거로 인정하지 않는다.
		if (needle.length() < 6) {
			return false;
		}
		return normalizeForMatch(bodyText).contains(needle);
	}

	/** 모델은 원문의 둥근 따옴표를 곧은 따옴표로 바꿔 인용하곤 한다. {@code \p{Punct}} 는 곧은 것만 지운다. */
	private static final String CURLY_QUOTES = "“”„‟‘’‚‛";

	private static String normalizeForMatch(String value) {
		return value.replaceAll("[\\s\\p{Punct}·~∼〜" + CURLY_QUOTES + "]", "");
	}

	/** 따옴표 모양만 통일한다. 글자 수는 바뀌지 않는다. */
	static String straightenQuotes(String value) {
		return value.replaceAll("[“”„‟]", "\"").replaceAll("[‘’‚‛]", "'");
	}

	/**
	 * 인용문이 신청기간이 아닌 기간을 가리키는지 판정한다.
	 *
	 * <p>두 라벨이 함께 있으면(예: "신청기간 이후 근무기간은…") 신청기간 쪽을 신뢰한다.
	 * 라벨이 아무것도 없으면 판단 근거가 없으므로 막지 않는다 — 여기서 과하게 막으면
	 * 라벨 없이 날짜만 적힌 정상 공고가 전부 버려진다.
	 */
	static boolean isNonApplicationPeriod(String evidence) {
		if (evidence == null || evidence.isBlank()) {
			return false;
		}
		if (APPLICATION_LABEL.matcher(evidence).find()) {
			return false;
		}
		return NON_APPLICATION_LABEL.matcher(evidence).find();
	}

	/**
	 * 자격조건을 검증해 저장할 것만 남긴다.
	 *
	 * <p>기간과 같은 근거 인용 방식을 쓴다. 잘못된 조건은 기간 오류만큼 해롭다 —
	 * 없는 조건을 만들어내면 자격 있는 학생이 추천에서 조용히 탈락하고, 화면에는 근거 없는
	 * 자격 문구가 노출된다. 그래서 <b>본문에 없는 인용문은 통째로 버린다.</b>
	 *
	 * <p>거르는 것: 알 수 없는 유형, 본문에 없는 인용(환각), 너무 짧아 근거가 못 되는 인용,
	 * 유형·문장이 같은 중복, {@value #MAX_CONDITIONS} 개 초과분.
	 *
	 * @param bodyText LLM 에 넘긴 본문. 인용문 대조에 쓴다
	 */
	public List<ResolvedCondition> resolveConditions(ParsedNotice notice, String bodyText) {
		List<ResolvedCondition> resolved = new ArrayList<>();
		LinkedHashSet<String> seen = new LinkedHashSet<>();
		List<String> routes = resolveRoutes(notice, bodyText);

		for (ParsedNotice.Condition condition : notice.safeConditions()) {
			if (resolved.size() >= maxConditions(notice)) {
				break;
			}
			ConditionType type = parseConditionType(condition.type());
			if (type == null) {
				continue;
			}
			String evidence = condition.evidence() == null ? "" : condition.evidence().replaceAll("\\s+", " ").trim();
			if (!isEvidenceGrounded(evidence, bodyText)) {
				log.warn("[UnivLlmParser] 조건 근거 미확인 → 폐기. type={} evidence={}", type, evidence);
				continue;
			}
			String snippet = evidence.length() > MAX_SNIPPET_CHARS
					? evidence.substring(0, MAX_SNIPPET_CHARS)
					: evidence;
			ConditionRouteData route = routeOf(condition, routes);
			if (seen.add(type + "|" + snippet + "|" + route.number())) {
				resolved.add(new ResolvedCondition(type, snippet,
						parseNecessity(condition.safeNecessity(), type),
						condition.safeRefLabels(),
						parseOperator(condition.operator()),
						condition.valueInt(), condition.valueIntMax(), route));
			}
		}
		return resolved;
	}

	/**
	 * 통합 공고의 전형 이름. 조건을 전형별로 온전히 나눌 수 없으면 빈 목록이고, 그때는 모든 조건을
	 * 전형 미확인으로 저장한다. 일부만 나눠 두면 빠진 조건이나 전형이 눈에 띄지 않는다.
	 *
	 * <p>나눌 수 없는 경우: 전형이 둘 미만, 이름이 원문에 없음, 버린 조건이 있음, 전형을 모르는 조건이 있음,
	 * 필수 조건이 없는 전형이 있음.
	 */
	private static List<String> resolveRoutes(ParsedNotice notice, String bodyText) {
		if (!Boolean.TRUE.equals(notice.combined()) || hasDropped(notice, bodyText)) {
			return List.of();
		}
		List<String> names = notice.safeRoutes().stream().map(UnivNoticeLlmParser::routeName).distinct().toList();
		if (names.size() < 2 || !names.stream().allMatch(name -> isRouteNameGrounded(name, bodyText))) {
			return List.of();
		}
		Set<String> withRequired = new java.util.HashSet<>();
		for (ParsedNotice.Condition condition : notice.safeConditions()) {
			String route = routeName(condition.route());
			if (!route.equals(ParsedNotice.Condition.COMMON_ROUTE) && !names.contains(route)) {
				return List.of();
			}
			if (parseNecessity(condition.safeNecessity(), parseConditionType(condition.type()))
					== ConditionNecessity.REQUIRED) {
				withRequired.add(route);
			}
		}
		return withRequired.containsAll(names) ? names : List.of();
	}

	private static ConditionRouteData routeOf(ParsedNotice.Condition condition, List<String> routes) {
		if (routes.isEmpty()) {
			return ConditionRouteData.UNKNOWN;
		}
		int index = routes.indexOf(routeName(condition.route()));
		return index < 0 ? ConditionRouteData.COMMON : ConditionRouteData.route(index + 1, routes.get(index));
	}

	private static String routeName(String value) {
		return value == null ? "" : value.replaceAll("\\s+", " ").trim();
	}

	/** 장학금 이름은 짧은 것이 많아 조건 인용의 최소 길이를 적용하지 않는다. */
	private static boolean isRouteNameGrounded(String name, String bodyText) {
		String needle = normalizeForMatch(name);
		return needle.length() >= 2 && name.length() <= ConditionRouteData.MAX_NAME_LENGTH && bodyText != null
				&& !name.equals(ParsedNotice.Condition.COMMON_ROUTE)
				&& normalizeForMatch(bodyText).contains(needle);
	}

	private static int maxConditions(ParsedNotice notice) {
		return Boolean.TRUE.equals(notice.combined()) ? MAX_COMBINED_CONDITIONS : MAX_CONDITIONS;
	}

	/** 저장하지 못하고 버린 조건이 있는지. 있으면 저장된 조건만으로 자격을 확정할 수 없다. */
	public boolean hasDroppedConditions(ParsedNotice notice, String bodyText) {
		return hasDropped(notice, bodyText);
	}

	private static boolean hasDropped(ParsedNotice notice, String bodyText) {
		return notice.safeConditions().size() > maxConditions(notice) || notice.safeConditions().stream()
				.anyMatch(condition -> parseConditionType(condition.type()) == null
						|| !isEvidenceGrounded(condition.evidence(), bodyText));
	}

	/**
	 * 자격요건인지 우대사항인지 읽는다. 알 수 없는 값은 {@code REQUIRED} 로 둔다 —
	 * 우대를 자격으로 잘못 보면 추천이 좁아질 뿐이지만, 반대는 지원할 수 없는 장학금을 추천하게 된다.
	 *
	 * <p>{@code FINANCIAL_AID_TYPE} 은 지원 성격이지 자격이 아니라 LLM 답변과 무관하게 우대로 강제한다.
	 */
	private static ConditionNecessity parseNecessity(String value, ConditionType type) {
		if (type == ConditionType.FINANCIAL_AID_TYPE) {
			return ConditionNecessity.PREFERRED;
		}
		try {
			return ConditionNecessity.valueOf(value.toUpperCase());
		} catch (IllegalArgumentException e) {
			return ConditionNecessity.REQUIRED;
		}
	}

	/** 알 수 없는 연산자는 EQ 로 둔다(기존 저장 규약). */
	private static ConditionOperator parseOperator(String value) {
		if (value == null || value.isBlank()) {
			return ConditionOperator.EQ;
		}
		try {
			return ConditionOperator.valueOf(value.trim().toUpperCase());
		} catch (IllegalArgumentException e) {
			log.warn("[UnivLlmParser] 알 수 없는 연산자 '{}' → EQ 로 둠", value);
			return ConditionOperator.EQ;
		}
	}

	/** 프롬프트에 없는 값이나 오타가 오면 조건을 만들지 않는다(틀린 조건보다 없는 편이 낫다). */
	private static ConditionType parseConditionType(String value) {
		if (value == null || value.isBlank()) {
			return null;
		}
		try {
			return ConditionType.valueOf(value.trim().toUpperCase());
		} catch (IllegalArgumentException e) {
			log.warn("[UnivLlmParser] 알 수 없는 조건 유형 '{}' → 조건 폐기", value);
			return null;
		}
	}

	/** 금액·인원처럼 범위를 벗어나면 오추출이 분명한 값을 걸러낸다. */
	public Long resolveAmount(Long amount) {
		return amount != null && amount > 0 && amount <= MAX_AMOUNT ? amount : null;
	}

	public Integer resolveSelectionCount(Integer count) {
		return count != null && count > 0 && count <= MAX_SELECTION_COUNT ? count : null;
	}

	/** 알 수 없는 값이 오면 INTERNAL 로 둔다(교내 공지가 기본이므로 가장 덜 틀린 선택). */
	public ScholarshipType resolveType(String value) {
		if (value == null) {
			return ScholarshipType.INTERNAL;
		}
		try {
			return ScholarshipType.valueOf(value.trim().toUpperCase());
		} catch (IllegalArgumentException e) {
			log.warn("[UnivLlmParser] 알 수 없는 장학 유형 '{}' → INTERNAL", value);
			return ScholarshipType.INTERNAL;
		}
	}

	private static LocalDate parseDate(String value) {
		if (value == null || value.isBlank()) {
			return null;
		}
		try {
			return LocalDate.parse(value.trim());
		} catch (Exception e) {
			return null;
		}
	}

	public record Period(LocalDateTime start, LocalDateTime end) {
	}

	/**
	 * 검증을 통과한 자격조건. {@code snippet} 은 본문 원문이라 그대로 valueString 이 된다.
	 *
	 * @param refLabels 마스터에서 찾을 라벨. ID 해석은 서버가 한다 — LLM 에게 검증할 수 없는
	 *                  숫자를 고르게 하지 않는다.
	 * @param route     걸리는 전형. 통합 공고가 아니거나 나누지 못했으면 {@link ConditionRouteData#UNKNOWN}
	 */
	public record ResolvedCondition(
			ConditionType type,
			String snippet,
			ConditionNecessity necessity,
			List<String> refLabels,
			ConditionOperator operator,
			Integer valueInt,
			Integer valueIntMax,
			ConditionRouteData route
	) {
	}
}
