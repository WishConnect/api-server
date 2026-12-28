package com.wishconnect.domain.scholarship.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.wishconnect.domain.scholarship.client.ScholarshipApiClient;
import com.wishconnect.domain.scholarship.client.ScholarshipApiItem;
import com.wishconnect.domain.scholarship.client.ScholarshipEndpoint;
import com.wishconnect.domain.scholarship.config.ScholarshipApiProperties;
import com.wishconnect.domain.scholarship.dto.ScholarshipEndpointSyncResponse;
import com.wishconnect.domain.scholarship.dto.ScholarshipSyncResponse;
import com.wishconnect.domain.scholarship.eligibility.EligibilityCriteria.DataStatus;
import com.wishconnect.domain.scholarship.entity.ParseStatus;
import com.wishconnect.domain.scholarship.entity.RawScholarship;
import com.wishconnect.domain.scholarship.entity.Scholarship;
import com.wishconnect.domain.scholarship.repository.RawScholarshipRepository;
import com.wishconnect.domain.scholarship.repository.ScholarshipConditionRepository;
import com.wishconnect.domain.scholarship.repository.ScholarshipDocumentRepository;
import com.wishconnect.domain.scholarship.repository.ScholarshipRepository;
import com.wishconnect.domain.scholarship.util.ScholarshipMapper;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;

/*
장학금 동기화 전체 흐름을 조율하는 서비스입니다.
외부 API 호출, raw 저장, 정제 테이블 저장 순서를 관리하고 세부 파싱은 ScholarshipMapper에 위임합니다.
 */
@Service
@Profile("!test")
public class ScholarshipSyncService {

	private static final Logger log = LoggerFactory.getLogger(ScholarshipSyncService.class);
	private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {
	};

	private final ScholarshipApiClient scholarshipApiClient;
	private final ScholarshipApiProperties properties;
	private final RawScholarshipRepository rawScholarshipRepository;
	private final ScholarshipRepository scholarshipRepository;
	private final ScholarshipDocumentRepository scholarshipDocumentRepository;
	private final ScholarshipConditionRepository scholarshipConditionRepository;
	private final ScholarshipMapper scholarshipMapper;
	private final TransactionTemplate transactionTemplate;
	private final ObjectMapper objectMapper;

	public ScholarshipSyncService(
		ScholarshipApiClient scholarshipApiClient,
		ScholarshipApiProperties properties,
		RawScholarshipRepository rawScholarshipRepository,
		ScholarshipRepository scholarshipRepository,
		ScholarshipDocumentRepository scholarshipDocumentRepository,
		ScholarshipConditionRepository scholarshipConditionRepository,
		ScholarshipMapper scholarshipMapper,
		TransactionTemplate transactionTemplate,
		ObjectMapper objectMapper
	) {
		this.scholarshipApiClient = scholarshipApiClient;
		this.properties = properties;
		this.rawScholarshipRepository = rawScholarshipRepository;
		this.scholarshipRepository = scholarshipRepository;
		this.scholarshipDocumentRepository = scholarshipDocumentRepository;
		this.scholarshipConditionRepository = scholarshipConditionRepository;
		this.scholarshipMapper = scholarshipMapper;
		this.transactionTemplate = transactionTemplate;
		this.objectMapper = objectMapper;
	}

	public ScholarshipSyncResponse sync() {
		List<ScholarshipApiItem> items = scholarshipApiClient.fetchScholarships();
		log.info("Saving raw scholarships. count={}", items.size());
		Map<ScholarshipEndpoint, Integer> endpointCounts = countByEndpoint(items);
		int savedCount = 0;
		int failedCount = 0;

		for (ScholarshipApiItem item : items) {
			try {
				transactionTemplate.executeWithoutResult(status -> saveItem(item));
				savedCount++;
				if (savedCount % 100 == 0) {
					log.info("Saved raw scholarships. savedCount={}, failedCount={}", savedCount, failedCount);
				}
			} catch (RuntimeException exception) {
				failedCount++;
				log.warn("Failed to save raw scholarship. endpointPath={}", item.endpointPath(), exception);
			}
		}

		log.info("Finished saving raw scholarships. fetchedCount={}, savedCount={}, failedCount={}", items.size(), savedCount, failedCount);
		return new ScholarshipSyncResponse(items.size(), savedCount, failedCount, toEndpointResponses(endpointCounts));
	}

	private void saveItem(ScholarshipApiItem item) {
		String endpointPath = item.endpointPath();
		String resolvedSourceId = resolveSourceId(endpointPath, item.payload());
		String sourceUrl = resolveSourceUrl(endpointPath);

		Map<String, Object> rawJson = objectMapper.convertValue(item.payload(), MAP_TYPE);
		RawScholarship rawScholarship = rawScholarshipRepository
			.findBySourceAndSourceId(properties.sourceName(), resolvedSourceId)
			.orElseGet(() -> RawScholarship.builder()
				.source(properties.sourceName())
				.sourceUrl(sourceUrl)
				.sourceId(resolvedSourceId)
				.rawJson(rawJson)
				.parseStatus(ParseStatus.PENDING)
				.build());

		if (rawScholarship.isDismissed()) {
			// 관리자가 만료 처리한 원본: 본문만 최신으로 두고 상태·만료 표시·연결 장학금은 건드리지 않는다.
			rawScholarship.refreshDismissedBody(sourceUrl, rawJson);
			rawScholarshipRepository.save(rawScholarship);
			log.info("[ScholarshipSync] 만료 처리된 원본 건너뜀 rawId={}", rawScholarship.getId());
			return;
		}
		rawScholarship.updateRawData(sourceUrl, rawJson);
		Scholarship linked = rawScholarship.getScholarship();
		if ((linked == null || !linked.isPeriodLocked()) && scholarshipMapper.isClosed(item.payload())) {
			deactivateParsedData(linked);
			rawScholarship.markSkipped("모집종료일이 지난 장학금입니다.");
			rawScholarshipRepository.save(rawScholarship);
			return;
		}

		Scholarship previouslyLinkedScholarship = rawScholarship.getScholarship();
		String dedupKey = scholarshipMapper.createDedupKey(item.payload());
		Scholarship existingScholarship = scholarshipRepository.findByDedupKey(dedupKey)
			.orElse(previouslyLinkedScholarship);
		Scholarship scholarship = scholarshipRepository.save(
			scholarshipMapper.toScholarship(item.payload(), existingScholarship, properties)
		);
		rawScholarship.markParsed(scholarship);
		rawScholarshipRepository.save(rawScholarship);
		deactivatePreviousParsedDataIfUnused(previouslyLinkedScholarship, scholarship);
		replaceDocuments(scholarship, item.payload());
		// source_id 에 원문 해시가 들어 있어, 이미 연결된 원본이면 원문이 그대로라는 뜻이다.
		boolean sameSource = previouslyLinkedScholarship != null
			&& Objects.equals(previouslyLinkedScholarship.getId(), scholarship.getId());
		replaceConditions(scholarship, item.payload(), sameSource);
	}

	private void deactivatePreviousParsedDataIfUnused(Scholarship previousScholarship, Scholarship currentScholarship) {
		if (previousScholarship == null || Objects.equals(previousScholarship.getId(), currentScholarship.getId())) {
			return;
		}

		rawScholarshipRepository.flush();
		if (rawScholarshipRepository.countByScholarship(previousScholarship) == 0) {
			deactivateParsedData(previousScholarship);
		}
	}

	/*
	목록에서 내려야 하는 장학금을 처리합니다. 행 자체는 남기고 소프트 삭제만 합니다.

	예전에는 scholarshipRepository.delete() 로 물리 삭제했는데, scholarship 을 참조하는 FK 가
	9개 테이블(essay, scrap, notification_dispatch_log, scholarship_recommendation,
	scholarship_report 등)에 있고 전부 ON DELETE NO ACTION 이라 삭제가 실패했습니다.
	그러면 saveItem 트랜잭션 전체가 롤백돼 **그 공고가 아예 저장되지 않았습니다**
	(운영 로그 기준 FK 위반 792건, 그로 인한 저장 실패 198건).

	설령 FK 가 없어 삭제가 성공했더라도 사용자의 스크랩·자소서까지 함께 지워졌을 것이므로
	물리 삭제 자체가 잘못된 설계였습니다. 조회 쿼리는 이미 전부
	deletedAt IS NULL / active = true 로 걸러내므로 소프트 삭제만으로 목록에서 사라집니다.

	하위 데이터(document·condition)는 재수집으로 대체되는 파생 데이터라 그대로 삭제합니다.
	특히 condition 을 남기면 ConditionExtractionService 가 내려간 장학금까지 LLM 추출 대상으로
	잡아 비용이 새어나갑니다.
	 */
	private void deactivateParsedData(Scholarship scholarship) {
		if (scholarship == null) {
			return;
		}
		scholarshipDocumentRepository.deleteByScholarship(scholarship);
		if (!scholarship.isEligibilityLocked()) {
			scholarshipConditionRepository.deleteByScholarship(scholarship);
			// 조건만 지우고 "추출 완료"로 두면 다시 열렸을 때 제한 없는 공고처럼 보인다.
			scholarship.resetEligibility(DataStatus.UNVERIFIED);
		}
		scholarship.softDelete();
		scholarshipRepository.save(scholarship);
	}

	private void replaceDocuments(Scholarship scholarship, JsonNode item) {
		scholarshipDocumentRepository.deleteByScholarship(scholarship);
		scholarshipDocumentRepository.saveAll(scholarshipMapper.toDocuments(scholarship, item));
	}

	/**
	 * 공공데이터 필드로 조건을 다시 만든다. 잠긴 공고는 건드리지 않는다.
	 *
	 * <p>LLM 이 원문을 읽어 채운 조건은 원문이 그대로면 두고, 바뀌었으면 필드 값으로 되돌린 뒤 다시 확인받는다.
	 */
	private void replaceConditions(Scholarship scholarship, JsonNode item, boolean sameSource) {
		if (scholarship.isEligibilityLocked()) {
			if (!sameSource) {
				log.info("[ScholarshipSync] 자격 정보 잠금 — 원문이 바뀌었지만 조건을 유지합니다. scholarshipId={}",
					scholarship.getId());
			}
			return;
		}
		if (scholarship.getEligibilityDataStatus() != DataStatus.UNVERIFIED) {
			if (sameSource) {
				return;
			}
			scholarship.resetEligibility(DataStatus.REVIEW_REQUIRED);
		}
		scholarshipConditionRepository.deleteByScholarship(scholarship);
		scholarshipConditionRepository.saveAll(scholarshipMapper.toConditions(scholarship, item));
	}

	private String resolveSourceId(String endpointPath, JsonNode item) {
		return endpointPath + ":" + sha256(item.toString());
	}

	private String resolveSourceUrl(String endpointPath) {
		if (StringUtils.hasText(properties.sourceUrl())) {
			return properties.sourceUrl();
		}
		return properties.baseUrlOrDefault() + endpointPath;
	}

	private Map<ScholarshipEndpoint, Integer> countByEndpoint(List<ScholarshipApiItem> items) {
		Map<ScholarshipEndpoint, Integer> result = new LinkedHashMap<>();
		for (ScholarshipApiItem item : items) {
			result.merge(item.endpoint(), 1, Integer::sum);
		}
		return result;
	}

	private List<ScholarshipEndpointSyncResponse> toEndpointResponses(Map<ScholarshipEndpoint, Integer> endpointCounts) {
		return endpointCounts.entrySet()
			.stream()
			.map(entry -> new ScholarshipEndpointSyncResponse(
				entry.getKey().dateText(),
				entry.getKey().description(),
				entry.getKey().path(),
				entry.getValue()
			))
			.toList();
	}

	private String sha256(String value) {
		try {
			MessageDigest messageDigest = MessageDigest.getInstance("SHA-256");
			byte[] digest = messageDigest.digest(value.getBytes(StandardCharsets.UTF_8));
			StringBuilder result = new StringBuilder();
			for (byte b : digest) {
				result.append(String.format("%02x", b));
			}
			return result.toString();
		} catch (NoSuchAlgorithmException exception) {
			throw new IllegalStateException("SHA-256 algorithm is not available.", exception);
		}
	}

	/** 마감일이 지난 공고를 일괄 CLOSED/비활성 처리한다(배치 선행 스텝). */
	@Transactional
	public int closeExpired() {
		return scholarshipRepository.closeExpired(java.time.LocalDateTime.now());
	}
}