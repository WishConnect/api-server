package com.wishconnect.domain.scholarship.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.BooleanNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.NullNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.TextNode;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.StreamSupport;

/**
 * 감사 로그 스냅샷(JSON)을 필드 단위로 비교한다. 복구 미리보기·필드 선택 복구·변경 요약이 같은 기준을 쓴다.
 *
 * <p>스냅샷은 두 가지 모양이다.
 * <ul>
 *   <li>{@link Kind#ADMIN_SNAPSHOT} — 수기 수정·내리기({@code ScholarshipAdminSnapshot}). 장학금 필드가 평평하게 있다.</li>
 *   <li>{@link Kind#AGGREGATE} — 통합 수정({@code AdminScholarshipEditSnapshot}).
 *       {@code scholarship} 객체 + {@code conditions}·{@code documents}·{@code timeline} 배열.</li>
 * </ul>
 *
 * <p>{@link #TIMELINE}·{@link #PERIOD_LOCKED} 는 2026-10 에 생겼다. 그 이전 스냅샷에는 키가 없으므로,
 * 한쪽이라도 키가 없으면 "모름"으로 보고 바뀐 필드로 치지 않는다(빈 일정으로 오인해 복구 대상에 올리지 않기 위해).
 * 대상 학교·검수 상태·자격 잠금과 조건의 단위({@code criterion})는 2026-12 에 생겼고 같은 규칙을 쓴다.
 *
 * <p>비교 전에 정규화한다: 날짜는 초 단위로 자르고(저장 정밀도 차이로 "바뀐 것처럼" 보이는 것을 막는다),
 * 조건·서류는 행 ID 를 뺀다(통합 수정은 조건을 지우고 다시 만들어 ID 가 매번 바뀐다).
 */
public final class ScholarshipChangeFields {

	public enum Kind { ADMIN_SNAPSHOT, AGGREGATE }

	/** 모집 상태. 복구 화면에서 기본으로 선택하지 않는다(마감 처리를 되돌리는 사고가 있었다). */
	public static final String RECRUITMENT_STATUS = "recruitmentStatus";
	/** 내리기 상태. ADMIN_SNAPSHOT 의 deletedAt 을 "삭제됨 여부" 로 본다. */
	public static final String DELETED = "deleted";
	public static final String CONDITIONS = "conditions";
	public static final String DOCUMENTS = "documents";
	/** 선발 일정 배열(스냅샷 최상위). */
	public static final String TIMELINE = "timeline";
	/** 모집기간 수기 고정(scholarship 객체 안). */
	public static final String PERIOD_LOCKED = "periodLocked";
	/** 대상 학교 범위·학교·근거 묶음(scholarship 객체 안). 셋이 함께 바뀌어야 뜻이 맞아 한 필드로 다룬다. */
	public static final String TARGET_SCHOOL = "targetSchool";
	/** 자격 데이터 검수 상태와 제한 없음 근거(scholarship 객체 안). */
	public static final String ELIGIBILITY_STATUS = "eligibilityStatus";
	public static final String ELIGIBILITY_LOCKED = "eligibilityLocked";
	private static final String CRITERION = "criterion";

	private static final Map<String, String> LABELS = new LinkedHashMap<>();
	private static final Set<String> DATE_FIELDS = Set.of("applicationStartAt", "applicationEndAt", "deletedAt");
	private static final DateTimeFormatter SECONDS = DateTimeFormatter.ISO_LOCAL_DATE_TIME;

	static {
		LABELS.put("title", "제목");
		LABELS.put("provider", "기관");
		LABELS.put("summary", "요약");
		LABELS.put("description", "설명");
		LABELS.put("scholarshipType", "유형");
		LABELS.put(RECRUITMENT_STATUS, "모집 상태");
		LABELS.put("applicationStartAt", "모집 시작");
		LABELS.put("applicationEndAt", "모집 마감");
		LABELS.put("selectionCount", "선발 인원");
		LABELS.put("amount", "금액");
		LABELS.put("homepageUrl", "홈페이지");
		LABELS.put("detailUrl", "상세 URL");
		LABELS.put("noticeKind", "공지 종류");
		LABELS.put("combined", "통합 공고");
		LABELS.put("submissionMethod", "제출 방법");
		LABELS.put("submissionChannel", "제출 경로");
		LABELS.put("submissionEvidence", "제출 근거");
		LABELS.put("contact", "문의처");
		LABELS.put("essayRequirement", "자소서 필요");
		LABELS.put("essayEvidence", "자소서 근거");
		LABELS.put("interviewRequirement", "면접 필요");
		LABELS.put("interviewEvidence", "면접 근거");
		LABELS.put("verified", "검수 완료");
		LABELS.put(DELETED, "내리기(삭제) 상태");
		LABELS.put(CONDITIONS, "자격·우대 조건");
		LABELS.put(DOCUMENTS, "제출 서류");
		LABELS.put(TIMELINE, "선발 일정");
		LABELS.put(PERIOD_LOCKED, "모집기간 수기 고정");
		LABELS.put(TARGET_SCHOOL, "대상 학교");
		LABELS.put(ELIGIBILITY_STATUS, "자격 검수 상태");
		LABELS.put(ELIGIBILITY_LOCKED, "자격 정보 잠금");
	}

	private static final List<String> ADMIN_FIELDS = List.of("title", "provider", "summary", "description",
			"scholarshipType", RECRUITMENT_STATUS, "applicationStartAt", "applicationEndAt", "selectionCount",
			"amount", "homepageUrl", "verified", DELETED);

	private static final List<String> AGGREGATE_FIELDS = List.of("title", "provider", "summary", "description",
			"scholarshipType", RECRUITMENT_STATUS, "applicationStartAt", "applicationEndAt", PERIOD_LOCKED,
			"selectionCount", "amount", "homepageUrl", "detailUrl", "noticeKind", "combined", "submissionMethod",
			"submissionChannel", "submissionEvidence", "contact", "essayRequirement", "essayEvidence",
			"interviewRequirement", "interviewEvidence", TARGET_SCHOOL, CONDITIONS, ELIGIBILITY_STATUS,
			ELIGIBILITY_LOCKED, DOCUMENTS, TIMELINE);

	/** 나중에 생긴 필드. 옛 스냅샷에 키가 없을 수 있다. */
	private static final Set<String> LATER_FIELDS = Set.of(TIMELINE, PERIOD_LOCKED, TARGET_SCHOOL,
			ELIGIBILITY_STATUS, ELIGIBILITY_LOCKED);

	private ScholarshipChangeFields() {
	}

	public static Kind kindOf(JsonNode snapshot) {
		return snapshot != null && snapshot.has("scholarship") ? Kind.AGGREGATE : Kind.ADMIN_SNAPSHOT;
	}

	public static List<String> fields(Kind kind) {
		return kind == Kind.AGGREGATE ? AGGREGATE_FIELDS : ADMIN_FIELDS;
	}

	public static String label(String field) {
		return LABELS.getOrDefault(field, field);
	}

	/** 비교·표시용으로 정규화한 값. 없으면 NullNode. */
	public static JsonNode value(Kind kind, JsonNode snapshot, String field) {
		if (snapshot == null || snapshot.isNull()) {
			return NullNode.getInstance();
		}
		if (kind == Kind.ADMIN_SNAPSHOT) {
			if (DELETED.equals(field)) {
				JsonNode deletedAt = snapshot.get("deletedAt");
				return BooleanNode.valueOf(deletedAt != null && !deletedAt.isNull());
			}
			return normalize(field, snapshot.get(field));
		}
		if (CONDITIONS.equals(field) || DOCUMENTS.equals(field) || TIMELINE.equals(field)) {
			return withoutIds(snapshot.get(field));
		}
		JsonNode scholarship = snapshot.get("scholarship");
		return normalize(field, scholarship == null ? null : scholarship.get(field));
	}

	/**
	 * 스냅샷에 그 필드가 기록돼 있는지. 옛 통합 수정 스냅샷에는 {@link #TIMELINE}·{@link #PERIOD_LOCKED} 가 없다.
	 * 다른 필드는 늘 있다고 본다.
	 */
	public static boolean recorded(Kind kind, JsonNode snapshot, String field) {
		if (kind != Kind.AGGREGATE || !LATER_FIELDS.contains(field)) {
			return true;
		}
		if (snapshot == null || snapshot.isNull()) {
			return false;
		}
		return TIMELINE.equals(field) ? snapshot.has(TIMELINE) : snapshot.path("scholarship").has(field);
	}

	/**
	 * 정규화한 두 값이 같은지. JSON 에서 읽은 수와 객체에서 만든 수의 자료형 차이는 무시한다.
	 * 한쪽 조건에 단위 기록이 없으면(옛 기록) 단위는 비교하지 않는다.
	 */
	public static boolean same(String field, JsonNode a, JsonNode b) {
		if (CONDITIONS.equals(field) && (lacksCriterion(a) || lacksCriterion(b))) {
			return sameNode(withoutCriterion(a), withoutCriterion(b));
		}
		return sameNode(a, b);
	}

	private static boolean sameNode(JsonNode a, JsonNode b) {
		return a.equals((x, y) -> x.isNumber() && y.isNumber()
				? x.decimalValue().compareTo(y.decimalValue()) : x.equals(y) ? 0 : 1, b);
	}

	private static boolean lacksCriterion(JsonNode conditions) {
		return StreamSupport.stream(conditions.spliterator(), false).anyMatch(row -> !row.hasNonNull(CRITERION));
	}

	private static JsonNode withoutCriterion(JsonNode conditions) {
		JsonNode copy = conditions.deepCopy();
		copy.forEach(row -> {
			if (row instanceof ObjectNode object) object.remove(CRITERION);
		});
		return copy;
	}

	/** {@code before} 와 {@code after} 사이에서 바뀐 필드(카탈로그 순서). */
	public static List<String> changed(Kind kind, JsonNode before, JsonNode after) {
		List<String> changed = new ArrayList<>();
		for (String field : fields(kind)) {
			if (!recorded(kind, before, field) || !recorded(kind, after, field)) {
				continue;
			}
			if (!same(field, value(kind, before, field), value(kind, after, field))) {
				changed.add(field);
			}
		}
		return changed;
	}

	/**
	 * 감사 로그 detail 에 붙일 한 줄 요약. 예: "변경: 제목, 모집 상태(OPEN→CLOSED), 자격·우대 조건(3→2건)".
	 * 값 전체는 before_json/after_json 에 남으므로 여기서는 무엇이 바뀌었는지만 보이게 한다.
	 */
	public static String summarize(Kind kind, JsonNode before, JsonNode after) {
		List<String> parts = new ArrayList<>();
		for (String field : changed(kind, before, after)) {
			JsonNode from = value(kind, before, field);
			JsonNode to = value(kind, after, field);
			if (TIMELINE.equals(field)) {
				int rows = changedRows(from, to);
				parts.add(rows == 0 ? label(field) + " 순서 변경" : label(field) + " " + rows + "건 변경");
			} else if (ELIGIBILITY_STATUS.equals(field)) {
				parts.add(label(field) + "(" + text(from.get("dataStatus")) + "→" + text(to.get("dataStatus")) + ")");
			} else if (from.isArray() || to.isArray()) {
				parts.add(label(field) + "(" + from.size() + "→" + to.size() + "건)");
			} else if (RECRUITMENT_STATUS.equals(field) || DELETED.equals(field) || field.endsWith("Requirement")
					|| "scholarshipType".equals(field) || PERIOD_LOCKED.equals(field) || ELIGIBILITY_LOCKED.equals(field)) {
				parts.add(label(field) + "(" + text(from) + "→" + text(to) + ")");
			} else {
				parts.add(label(field));
			}
		}
		return parts.isEmpty() ? "변경 없음" : "변경: " + String.join(", ", parts);
	}

	/**
	 * 행 단위로 몇 건이 바뀌었는지. 그대로인 행(내용이 같은 행)을 빼고 남은 삭제·추가 중 많은 쪽을 센다 —
	 * 한 행을 고치면 1건, 하나 지우고 둘 넣으면 2건. 순서만 바뀌었으면 0.
	 */
	static int changedRows(JsonNode before, JsonNode after) {
		List<JsonNode> removed = rowsWithoutOrder(before);
		List<JsonNode> added = rowsWithoutOrder(after);
		for (java.util.Iterator<JsonNode> it = removed.iterator(); it.hasNext(); ) {
			if (added.remove(it.next())) {
				it.remove();
			}
		}
		return Math.max(removed.size(), added.size());
	}

	private static List<JsonNode> rowsWithoutOrder(JsonNode array) {
		List<JsonNode> rows = new ArrayList<>();
		if (array == null || !array.isArray()) {
			return rows;
		}
		for (JsonNode element : array) {
			JsonNode copy = element.deepCopy();
			if (copy.isObject()) {
				((ObjectNode) copy).remove("displayOrder");
			}
			rows.add(copy);
		}
		return rows;
	}

	private static String text(JsonNode value) {
		return value == null || value.isNull() ? "없음" : value.asText();
	}

	private static JsonNode normalize(String field, JsonNode value) {
		if (value == null || value.isNull() || value.isMissingNode()) {
			return NullNode.getInstance();
		}
		if (DATE_FIELDS.contains(field) && value.isTextual()) {
			try {
				return TextNode.valueOf(LocalDateTime.parse(value.asText()).truncatedTo(ChronoUnit.SECONDS)
						.format(SECONDS));
			} catch (DateTimeParseException ignored) {
				return value;
			}
		}
		if (value.isTextual() && value.asText().isEmpty()) {
			// 빈 문자열과 null 은 화면에서 구분되지 않는다. 같은 값으로 본다.
			return NullNode.getInstance();
		}
		return value;
	}

	private static JsonNode withoutIds(JsonNode array) {
		ArrayNode result = JsonNodeFactory.instance.arrayNode();
		if (array == null || !array.isArray()) {
			return result;
		}
		for (JsonNode element : array) {
			if (!element.isObject()) {
				result.add(element);
				continue;
			}
			ObjectNode copy = element.deepCopy();
			copy.remove("id");
			JsonNode refs = copy.get("refs");
			if (refs != null && refs.isArray()) {
				// 참조는 집합이라 순서가 매번 다를 수 있다.
				ArrayNode sorted = JsonNodeFactory.instance.arrayNode();
				StreamSupport.stream(refs.spliterator(), false)
						.sorted(Comparator.comparing(JsonNode::toString))
						.forEach(sorted::add);
				copy.set("refs", sorted);
			}
			result.add(copy);
		}
		return result;
	}
}
