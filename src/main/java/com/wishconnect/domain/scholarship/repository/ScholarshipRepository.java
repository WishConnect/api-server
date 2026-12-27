package com.wishconnect.domain.scholarship.repository;

import com.wishconnect.domain.scholarship.entity.RecruitmentStatus;
import com.wishconnect.domain.scholarship.entity.Scholarship;
import com.wishconnect.domain.scholarship.entity.ScholarshipType;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/*
정제된 장학금 데이터(scholarship)를 저장하고 조회하는 Repository입니다.
raw_scholarship 파싱 단계가 붙으면 최종 서비스용 장학금 데이터를 이 Repository로 관리합니다.
 */
public interface ScholarshipRepository extends JpaRepository<Scholarship, Long>, JpaSpecificationExecutor<Scholarship> {

	Optional<Scholarship> findByDedupKey(String dedupKey);

	// 키워드 없을 때
	@Query("SELECT s FROM Scholarship s " +
			"WHERE s.active = true " +
			"AND s.deletedAt IS NULL AND s.reviewHeldAt IS NULL " +
			"AND (s.applicationEndAt IS NULL OR s.applicationEndAt >= :now) " +
			"AND (:category IS NULL OR s.scholarshipType = :category)")
	Page<Scholarship> findAllWithoutKeyword(
			@Param("category") ScholarshipType category,
			@Param("now") LocalDateTime now,
			Pageable pageable
	);

	// 키워드 있을 때
	@Query("SELECT s FROM Scholarship s " +
			"WHERE s.active = true " +
			"AND s.deletedAt IS NULL AND s.reviewHeldAt IS NULL " +
			"AND (s.applicationEndAt IS NULL OR s.applicationEndAt >= :now) " +
			"AND (:keywordType IS NULL OR s.scholarshipType = :keywordType) " +
			"AND (:keywordNoSpace IS NULL OR (" +
			"     LOWER(COALESCE(s.title, '')) IN :keywords " +
			"     OR LOWER(COALESCE(s.provider, '')) IN :keywords " +
			"     OR REPLACE(LOWER(COALESCE(s.title, '')), ' ', '') LIKE CONCAT('%', :keywordNoSpace, '%') " +
			"     OR REPLACE(LOWER(COALESCE(s.provider, '')), ' ', '') LIKE CONCAT('%', :keywordNoSpace, '%') " +
			"     OR REPLACE(LOWER(COALESCE(s.summary, '')), ' ', '') LIKE CONCAT('%', :keywordNoSpace, '%')" +
			")) " +
			"AND (:category IS NULL OR s.scholarshipType = :category)")
	Page<Scholarship> searchByKeyword(
			@Param("keywordNoSpace") String keywordNoSpace,
			@Param("keywords") List<String> keywords,
			@Param("keywordType") ScholarshipType keywordType,
			@Param("category") ScholarshipType category,
			@Param("now") LocalDateTime now,
			Pageable pageable
	);

	// relevance 정렬: 제목 정확 일치와 제목 포함을 가장 우선으로 둔다.
	@Query(value = "SELECT s FROM Scholarship s " +
			"WHERE s.active = true " +
			"AND s.deletedAt IS NULL AND s.reviewHeldAt IS NULL " +
			"AND (s.applicationEndAt IS NULL OR s.applicationEndAt >= :now) " +
			"AND (:keywordType IS NULL OR s.scholarshipType = :keywordType) " +
			"AND (:keywordNoSpace IS NULL OR (" +
			"     LOWER(COALESCE(s.title, '')) IN :keywords " +
			"     OR LOWER(COALESCE(s.provider, '')) IN :keywords " +
			"     OR REPLACE(LOWER(COALESCE(s.title, '')), ' ', '') LIKE CONCAT('%', :keywordNoSpace, '%') " +
			"     OR REPLACE(LOWER(COALESCE(s.provider, '')), ' ', '') LIKE CONCAT('%', :keywordNoSpace, '%') " +
			"     OR REPLACE(LOWER(COALESCE(s.summary, '')), ' ', '') LIKE CONCAT('%', :keywordNoSpace, '%')" +
			")) " +
			"AND (:category IS NULL OR s.scholarshipType = :category) " +
			"ORDER BY CASE " +
			"WHEN LOWER(COALESCE(s.title, '')) IN :keywords THEN 100 " +
			"WHEN REPLACE(LOWER(COALESCE(s.title, '')), ' ', '') LIKE CONCAT('%', :keywordNoSpace, '%') THEN 80 " +
			"WHEN LOWER(COALESCE(s.provider, '')) IN :keywords THEN 70 " +
			"WHEN REPLACE(LOWER(COALESCE(s.provider, '')), ' ', '') LIKE CONCAT('%', :keywordNoSpace, '%') THEN 60 " +
			"WHEN REPLACE(LOWER(COALESCE(s.summary, '')), ' ', '') LIKE CONCAT('%', :keywordNoSpace, '%') THEN 40 " +
			"ELSE 0 END DESC, s.createdAt DESC",
			countQuery = "SELECT COUNT(s) FROM Scholarship s " +
					"WHERE s.active = true " +
					"AND s.deletedAt IS NULL AND s.reviewHeldAt IS NULL " +
					"AND (s.applicationEndAt IS NULL OR s.applicationEndAt >= :now) " +
					"AND (:keywordType IS NULL OR s.scholarshipType = :keywordType) " +
					"AND (:keywordNoSpace IS NULL OR (" +
					"     LOWER(COALESCE(s.title, '')) IN :keywords " +
					"     OR LOWER(COALESCE(s.provider, '')) IN :keywords " +
					"     OR REPLACE(LOWER(COALESCE(s.title, '')), ' ', '') LIKE CONCAT('%', :keywordNoSpace, '%') " +
					"     OR REPLACE(LOWER(COALESCE(s.provider, '')), ' ', '') LIKE CONCAT('%', :keywordNoSpace, '%') " +
					"     OR REPLACE(LOWER(COALESCE(s.summary, '')), ' ', '') LIKE CONCAT('%', :keywordNoSpace, '%')" +
					")) " +
					"AND (:category IS NULL OR s.scholarshipType = :category)")
	Page<Scholarship> searchByKeywordOrderByRelevance(
			@Param("keywordNoSpace") String keywordNoSpace,
			@Param("keywords") List<String> keywords,
			@Param("keywordType") ScholarshipType keywordType,
			@Param("category") ScholarshipType category,
			@Param("now") LocalDateTime now,
			Pageable pageable
	);

	// 스크랩 필터 + 키워드 없을 때
	@Query("SELECT s FROM Scrap sc JOIN sc.scholarship s " +
			"WHERE sc.user.id = :userId " +
			"AND s.active = true AND s.deletedAt IS NULL AND s.reviewHeldAt IS NULL " +
			"AND (s.applicationEndAt IS NULL OR s.applicationEndAt >= :now) " +
			"AND (:category IS NULL OR s.scholarshipType = :category)")
	Page<Scholarship> findScrappedByUser(
			@Param("userId") UUID userId,
			@Param("category") ScholarshipType category,
			@Param("now") LocalDateTime now,
			Pageable pageable
	);

	// 스크랩 필터 + 키워드 있을 때
	@Query("SELECT s FROM Scrap sc JOIN sc.scholarship s " +
			"WHERE sc.user.id = :userId " +
			"AND s.active = true AND s.deletedAt IS NULL AND s.reviewHeldAt IS NULL " +
			"AND (s.applicationEndAt IS NULL OR s.applicationEndAt >= :now) " +
			"AND (:keywordType IS NULL OR s.scholarshipType = :keywordType) " +
			"AND (:keywordNoSpace IS NULL OR (" +
			"     LOWER(COALESCE(s.title, '')) IN :keywords " +
			"     OR LOWER(COALESCE(s.provider, '')) IN :keywords " +
			"     OR REPLACE(LOWER(COALESCE(s.title, '')), ' ', '') LIKE CONCAT('%', :keywordNoSpace, '%') " +
			"     OR REPLACE(LOWER(COALESCE(s.provider, '')), ' ', '') LIKE CONCAT('%', :keywordNoSpace, '%') " +
			"     OR REPLACE(LOWER(COALESCE(s.summary, '')), ' ', '') LIKE CONCAT('%', :keywordNoSpace, '%')" +
			")) " +
			"AND (:category IS NULL OR s.scholarshipType = :category)")
	Page<Scholarship> searchScrappedByUserAndKeyword(
			@Param("userId") UUID userId,
			@Param("keywordNoSpace") String keywordNoSpace,
			@Param("keywords") List<String> keywords,
			@Param("keywordType") ScholarshipType keywordType,
			@Param("category") ScholarshipType category,
			@Param("now") LocalDateTime now,
			Pageable pageable
	);

	@Query(value = "SELECT s FROM Scrap sc JOIN sc.scholarship s " +
			"WHERE sc.user.id = :userId " +
			"AND s.active = true AND s.deletedAt IS NULL AND s.reviewHeldAt IS NULL " +
			"AND (s.applicationEndAt IS NULL OR s.applicationEndAt >= :now) " +
			"AND (:keywordType IS NULL OR s.scholarshipType = :keywordType) " +
			"AND (:keywordNoSpace IS NULL OR (" +
			"     LOWER(COALESCE(s.title, '')) IN :keywords " +
			"     OR LOWER(COALESCE(s.provider, '')) IN :keywords " +
			"     OR REPLACE(LOWER(COALESCE(s.title, '')), ' ', '') LIKE CONCAT('%', :keywordNoSpace, '%') " +
			"     OR REPLACE(LOWER(COALESCE(s.provider, '')), ' ', '') LIKE CONCAT('%', :keywordNoSpace, '%') " +
			"     OR REPLACE(LOWER(COALESCE(s.summary, '')), ' ', '') LIKE CONCAT('%', :keywordNoSpace, '%')" +
			")) " +
			"AND (:category IS NULL OR s.scholarshipType = :category) " +
			"ORDER BY CASE " +
			"WHEN LOWER(COALESCE(s.title, '')) IN :keywords THEN 100 " +
			"WHEN REPLACE(LOWER(COALESCE(s.title, '')), ' ', '') LIKE CONCAT('%', :keywordNoSpace, '%') THEN 80 " +
			"WHEN LOWER(COALESCE(s.provider, '')) IN :keywords THEN 70 " +
			"WHEN REPLACE(LOWER(COALESCE(s.provider, '')), ' ', '') LIKE CONCAT('%', :keywordNoSpace, '%') THEN 60 " +
			"WHEN REPLACE(LOWER(COALESCE(s.summary, '')), ' ', '') LIKE CONCAT('%', :keywordNoSpace, '%') THEN 40 " +
			"ELSE 0 END DESC, s.createdAt DESC",
			countQuery = "SELECT COUNT(s) FROM Scrap sc JOIN sc.scholarship s " +
					"WHERE sc.user.id = :userId " +
					"AND s.active = true AND s.deletedAt IS NULL AND s.reviewHeldAt IS NULL " +
					"AND (s.applicationEndAt IS NULL OR s.applicationEndAt >= :now) " +
					"AND (:keywordType IS NULL OR s.scholarshipType = :keywordType) " +
					"AND (:keywordNoSpace IS NULL OR (" +
					"     LOWER(COALESCE(s.title, '')) IN :keywords " +
					"     OR LOWER(COALESCE(s.provider, '')) IN :keywords " +
					"     OR REPLACE(LOWER(COALESCE(s.title, '')), ' ', '') LIKE CONCAT('%', :keywordNoSpace, '%') " +
					"     OR REPLACE(LOWER(COALESCE(s.provider, '')), ' ', '') LIKE CONCAT('%', :keywordNoSpace, '%') " +
					"     OR REPLACE(LOWER(COALESCE(s.summary, '')), ' ', '') LIKE CONCAT('%', :keywordNoSpace, '%')" +
					")) " +
					"AND (:category IS NULL OR s.scholarshipType = :category)")
	Page<Scholarship> searchScrappedByUserAndKeywordOrderByRelevance(
			@Param("userId") UUID userId,
			@Param("keywordNoSpace") String keywordNoSpace,
			@Param("keywords") List<String> keywords,
			@Param("keywordType") ScholarshipType keywordType,
			@Param("category") ScholarshipType category,
			@Param("now") LocalDateTime now,
			Pageable pageable
	);

	/** 추천/큐레이팅 대상: 특정 모집 상태의 활성(삭제 안 된) 장학금 전체. */
	List<Scholarship> findAllByRecruitmentStatusAndActiveTrueAndDeletedAtIsNull(RecruitmentStatus recruitmentStatus);

	/**
	 * 추천/큐레이팅 대상 + 마감 가드: 마감일이 지난 공고는 상태값이 갱신되기 전이라도 제외한다.
	 * (피드에서 사라져 sync가 재방문하지 못한 좀비 OPEN 공고 방어)
	 */
	@Query("""
			select s from Scholarship s
			where s.recruitmentStatus in :status
			  and s.active = true
			  and s.deletedAt is null
			  and s.reviewHeldAt is null
			  and (s.applicationEndAt is null or s.applicationEndAt >= :now)
			""")
	List<Scholarship> findAllOpenForRecommendation(@Param("status") Collection<RecruitmentStatus> status,
												   @Param("now") LocalDateTime now);

	/** 알림 배치용: 특정 기간 안에 마감되는 활성 공고를 조회한다. */
	@Query("""
			select s from Scholarship s
			where s.recruitmentStatus = com.wishconnect.domain.scholarship.entity.RecruitmentStatus.OPEN
			  and s.active = true
			  and s.deletedAt is null
			  and s.reviewHeldAt is null
			  and s.applicationEndAt >= :start
			  and s.applicationEndAt < :end
			""")
	List<Scholarship> findOpenByApplicationEndAtBetween(@Param("start") LocalDateTime start,
														@Param("end") LocalDateTime end);

	/** 중복 탐지용: 삭제되지 않은 장학금을 최신순으로. 최근 수집분에 중복이 몰리므로 내림차순이다. */
	List<Scholarship> findByDeletedAtIsNullOrderByIdDesc(Pageable pageable);

	/**
	 * 중복 탐지의 묶기 단계용. <b>전체 공고</b>의 id·제목만 읽는다.
	 *
	 * <p>묶기는 LLM 을 쓰지 않아 비용이 없으므로 범위를 좁힐 이유가 없다. 오히려 좁히면
	 * 중복 쌍이 같은 창에 함께 담겨야만 잡히는데, 실제 중복은 며칠 차이로 들어온
	 * 출처가 다른 쌍이라 그 조건이 거의 성립하지 않는다.
	 */
	@Query("""
			select new com.wishconnect.domain.scholarship.dto.DedupScanRow(s.id, s.title, s.dedupScannedAt)
			from Scholarship s
			where s.deletedAt is null and s.title is not null
			""")
	List<com.wishconnect.domain.scholarship.dto.DedupScanRow> findDedupScanRows();

	/** 검수 대기(보류) 중인 살아 있는 장학금. 보류 건은 새로 들어온 것뿐이라 소수다. */
	@Query("select s from Scholarship s where s.reviewHeldAt is not null and s.deletedAt is null order by s.id")
	List<Scholarship> findReviewHeld();

	long countByReviewHeldAtIsNotNullAndDeletedAtIsNull();

	/** 중복 검사를 마친 공고에 시각을 찍는다. 다음 배치가 안 본 것부터 가져가게 하기 위함이다. */
	@Modifying(flushAutomatically = true)
	@Query("update Scholarship s set s.dedupScannedAt = :now where s.id in :ids")
	int markDedupScanned(@Param("ids") Collection<Long> ids, @Param("now") LocalDateTime now);

	/**
	 * 거주 요건 조건이 <b>아직 없는</b> 공고. 본문 근거로 조건을 채울 대상이다.
	 *
	 * <p>조건이 이미 있으면 건드리지 않는다. LLM 이나 공공데이터 필드로 채운 값을 규칙 스캔이
	 * 덮어쓰면 더 나쁜 값으로 되돌린다.
	 */
	@Query("""
			select s from Scholarship s
			where s.deletedAt is null
			  and s.eligibilityLocked = false
			  and not exists (
			      select 1 from ScholarshipCondition c
			      where c.scholarship = s and c.conditionType = :type)
			order by s.id
			""")
	List<Scholarship> findWithoutConditionType(
			@Param("type") com.wishconnect.domain.scholarship.entity.ConditionType type,
			Pageable pageable);

	/** 배치용: 마감일이 지났는데 CLOSED가 아닌 공고를 일괄 마감 처리한다. 처리 건수 반환. */
	@Modifying(clearAutomatically = true)
	@Query("""
			update Scholarship s
			set s.recruitmentStatus = com.wishconnect.domain.scholarship.entity.RecruitmentStatus.CLOSED,
			    s.active = false
			where s.recruitmentStatus <> com.wishconnect.domain.scholarship.entity.RecruitmentStatus.CLOSED
			  and s.applicationEndAt is not null
			  and s.applicationEndAt < :now
			""")
	int closeExpired(@Param("now") LocalDateTime now);

	/**
	 * 홈 달력용: 모집 시작일 <b>또는</b> 마감일이 해당 기간에 걸리는 공고.
	 *
	 * <p>추천용 조회({@link #findAllOpenForRecommendation})와 달리 OPEN 으로 좁히지 않는다.
	 * 달력은 "곧 모집이 시작되는 공고"도 보여줘야 하는데 그건 아직 UPCOMING 이기 때문이다.
	 * 마감이 지나 CLOSED 가 된 공고도 그 달 안이면 지난 일정으로 표시된다.
	 */
	@Query("""
			select s from Scholarship s
			where s.active = true
			  and s.deletedAt is null
			  and s.reviewHeldAt is null
			  and ((s.applicationStartAt >= :from and s.applicationStartAt < :to)
			    or (s.applicationEndAt >= :from and s.applicationEndAt < :to))
			""")
	List<Scholarship> findScheduledBetween(@Param("from") LocalDateTime from,
										   @Param("to") LocalDateTime to);

	/**
	 * 자동 보완 대상: 상세 URL을 찾거나 자동 일정을 갱신할 살아있는 API 공고.
	 *
	 * <p>"살아있는"의 정의를 세 겹으로 잡는다. 이미 끝난 공고를 보완해봐야 아무도 안 보는데
	 * 외부 검색·크롤링 비용만 나간다.
	 * <ul>
	 *   <li>{@code active = true} — 소프트 삭제·마감 처리분 제외</li>
	 *   <li>{@code recruitmentStatus <> CLOSED} — 상태값으로 한 번 더</li>
	 *   <li>마감일 가드 — 마감일이 지났는데 상태가 갱신되기 전인 좀비를 거른다.
	 *       추천 조회({@link #findAllOpenForRecommendation})가 쓰는 방식과 같다.
	 *       마감일이 아예 없는 상시모집분은 살아있는 것으로 본다.</li>
	 * </ul>
	 *
	 * <p><b>출처를 KOSAF 로 한정한다.</b> 대학 크롤링분은 {@code homepageUrl} 이 이미 공고 상세페이지
	 * (예: {@code .../artclView.do})라 보완할 것이 없다. 예전에는 {@code detailUrl is null} 만 보고
	 * 크롤링분 455건까지 대상에 넣어, 이미 멀쩡한 링크를 두고 검색을 돌려 전부 실패했다.
	 * 상세 응답은 {@code detailUrl} 이 없으면 {@code homepageUrl} 로 폴백하므로 사용자에게는 문제가 없다.
	 * (값을 복제하지 않는 이유: 수집기가 homepageUrl 을 갱신하면 복제본만 낡는다)
	 *
	 * <p>상세 URL 검색 실패는 14일, 이미 아는 상세 URL은 하루 뒤 다시 확인한다.
	 * API 날짜가 변경돼 enrichedAt이 비워진 공고는 우선 처리하며, 오래 확인하지 않은 순으로 순환한다.
	 */
	@Query("""
			select s from Scholarship s
			where s.active = true
			  and s.deletedAt is null
			  and s.primarySource = :source
			  and s.recruitmentStatus <> com.wishconnect.domain.scholarship.entity.RecruitmentStatus.CLOSED
			  and (s.applicationEndAt is null or s.applicationEndAt >= :now)
			  and (s.enrichedAt is null or s.detailUrl is null or s.detailUrl = ''
			       or (:collectSchedule = true and s.timelineLocked = false and not exists (
			           select 1 from ScholarshipTimeline t where t.scholarship = s
			             and t.origin <> com.wishconnect.domain.scholarship.entity.TimelineOrigin.LLM)))
			  and (s.enrichedAt is null
			       or (s.detailUrl is not null and s.detailUrl <> '' and s.enrichedAt < :knownDetailRetryBefore)
			       or ((s.detailUrl is null or s.detailUrl = '') and s.enrichedAt < :retryBefore))
			order by s.enrichedAt asc nulls first, s.applicationEndAt asc nulls last, s.id asc
			""")
	List<Scholarship> findEnrichmentTargets(@Param("source") String source,
			@Param("collectSchedule") boolean collectSchedule,
											@Param("now") LocalDateTime now,
											@Param("retryBefore") LocalDateTime retryBefore,
										@Param("knownDetailRetryBefore") LocalDateTime knownDetailRetryBefore,
											Pageable pageable);

	/**
	 * sitemap.xml 대상: 검색엔진에 노출할 공고의 id·최종 수정시각·모집 여부만 뽑는다.
	 *
	 * <p>네이버 서치어드바이저는 "사이트 내의 모든 URL 을 사이트맵에 담을 것"을 권장한다. 상세 페이지는
	 * 마감된 뒤에도 살아 있으므로({@code deletedAt} 만 보고 응답한다) 마감분도 담을 수 있게 열어 둔다.
	 * 다만 {@code active} 를 같이 내려, 사이트맵에서 우선순위를 낮춰 표기하도록 한다.
	 *
	 * <p>제외 기준은 목록·검색과 같게 맞춘다. 사이트맵에만 있고 서비스 안에서는 어디로도 갈 수 없는
	 * URL 을 흘리면 크롤러가 고아 페이지를 긁어간다.
	 * <ul>
	 *   <li>{@code deletedAt is null} — 소프트 삭제분 제외</li>
	 *   <li>{@code noticeKind <> GUIDE} — 안내문은 장학금이 아니라 목록에서도 뺀다</li>
	 *   <li>{@code includeClosed = false} 면 마감분({@code active = false})까지 제외</li>
	 * </ul>
	 *
	 * <p>최신 수정순으로 정렬한다. 상한({@code app.sitemap.max-urls})에 걸려 잘릴 때
	 * 살아남아야 하는 쪽은 방금 갱신된 공고다.
	 */
	@Query("""
			select s.id as id, s.updatedAt as updatedAt, s.active as active
			from Scholarship s
			where s.deletedAt is null
			  and s.reviewHeldAt is null
			  and (s.noticeKind is null
			       or s.noticeKind <> com.wishconnect.domain.scholarship.entity.NoticeKind.GUIDE)
			  and (s.active = true or :includeClosed = true)
			order by s.updatedAt desc
			""")
	List<ScholarshipSitemapEntry> findSitemapEntries(@Param("includeClosed") boolean includeClosed,
													Pageable pageable);

	// --- 관리자 화면 집계 -------------------------------------------------
	// 소프트 삭제분은 품질 지표에서 뺀다(이미 목록에서 내려간 공고라 고칠 대상이 아니다).

	/**
	 * 출처별 파싱 품질. 공공 API 와 대학 크롤링은 결함이 정반대라 출처를 나눠 봐야
	 * 어디를 고쳐야 하는지 드러난다.
	 */
	@Query("""
			select s.primarySource as source,
			       count(s) as total,
			       sum(case when s.summary is not null and s.summary <> '' then 1 else 0 end) as withSummary,
			       sum(case when s.amount is not null then 1 else 0 end) as withAmount,
			       sum(case when s.homepageUrl is not null and s.homepageUrl <> '' then 1 else 0 end) as withHomepageUrl
			from Scholarship s
			where s.deletedAt is null
			group by s.primarySource
			order by count(s) desc
			""")
	List<ScholarshipSourceAggregate> aggregateQualityBySource();

	long countByDeletedAtIsNotNull();

	long countByActiveTrueAndDeletedAtIsNull();

	long countByRecruitmentStatusAndDeletedAtIsNull(RecruitmentStatus recruitmentStatus);

	org.springframework.data.domain.Page<Scholarship>
	findByRecruitmentStatusAndDeletedAtIsNullOrderByCreatedAtAsc(
			RecruitmentStatus recruitmentStatus, org.springframework.data.domain.Pageable pageable);

	long countByCreatedAtGreaterThanEqual(LocalDateTime from);

	@Query("select max(s.lastSyncedAt) from Scholarship s")
	LocalDateTime findLastSyncedAt();

	/**
	 * 포스터가 붙은 장학금을 출처별로 센다. Image 는 엔티티 연관이 없어 조인이 안 되므로
	 * 포스터를 가진 id 집합을 넘겨 받는다. 호출 전에 비어 있지 않은지 확인할 것(IN () 은 문법 오류).
	 */
	@Query("""
			select s.primarySource as source, count(s) as total
			from Scholarship s
			where s.deletedAt is null and s.id in :ids
			group by s.primarySource
			""")
	List<Object[]> countBySourceForIds(@Param("ids") Collection<Long> ids);

	/**
	 * 엑셀 내보내기 대상. 내려간 공고(soft delete)는 고칠 대상이 아니라 뺀다.
	 * 출처끼리 모여야 팀원별로 나눠 맡기기 쉬워 출처 우선으로 정렬한다.
	 */
	@Query("""
			select s from Scholarship s
			where s.deletedAt is null
			order by s.primarySource asc, s.id asc
			""")
	List<Scholarship> findAllForExcelExport();

	/** 관리자 목록. 최근에 들어온 순서로 본다. 출처 필터는 null 이면 전체. */
	@Query("""
			select s from Scholarship s
			where (:source is null or s.primarySource = :source)
			order by s.createdAt desc, s.id desc
			""")
	List<Scholarship> findRecentForAdmin(@Param("source") String source, Pageable pageable);

	/** 관리자 전체 목록. 서비스 노출 여부와 무관하게 원본·파싱 결과를 찾아 검수한다. */
	@Query("""
			select s from Scholarship s
			where (:keyword is null
			       or lower(s.title) like lower(concat('%', :keyword, '%'))
			       or lower(coalesce(s.provider, '')) like lower(concat('%', :keyword, '%')))
			  and (:source is null or s.primarySource = :source)
			  and (:status is null or s.recruitmentStatus = :status)
			  and (:includeDeleted = true or s.deletedAt is null)
			""")
	org.springframework.data.domain.Page<Scholarship> searchForAdmin(
			@Param("keyword") String keyword,
			@Param("source") String source,
			@Param("status") RecruitmentStatus status,
			@Param("includeDeleted") boolean includeDeleted,
			Pageable pageable);

	/** 관리자 이상 탐지 큐. 정상 행 전체를 애플리케이션으로 가져오지 않고 의심 행만 조회한다. */
	@Query("""
			select s from Scholarship s
			where s.deletedAt is null
			  and (trim(s.title) = ''
			       or s.provider is null or trim(s.provider) = ''
			       or (s.applicationStartAt is not null and s.applicationEndAt is not null
			           and s.applicationStartAt > s.applicationEndAt)
			       or (s.recruitmentStatus = com.wishconnect.domain.scholarship.entity.RecruitmentStatus.OPEN
			           and s.applicationEndAt < current_timestamp)
			       or (s.recruitmentStatus in (
			             com.wishconnect.domain.scholarship.entity.RecruitmentStatus.OPEN,
			             com.wishconnect.domain.scholarship.entity.RecruitmentStatus.ALWAYS_OPEN)
			           and (s.homepageUrl is null or trim(s.homepageUrl) = '')
			           and (s.detailUrl is null or trim(s.detailUrl) = ''))
			       or (s.recruitmentStatus in (
			             com.wishconnect.domain.scholarship.entity.RecruitmentStatus.OPEN,
			             com.wishconnect.domain.scholarship.entity.RecruitmentStatus.ALWAYS_OPEN)
			           and not exists (select 1 from ScholarshipCondition c where c.scholarship = s)))
			""")
	org.springframework.data.domain.Page<Scholarship> findAdminAnomalies(Pageable pageable);



	/**
	 * 원본이 가리키지 않는 장학금 수.
	 *
	 * <p>{@code scholarship} 은 원본을 가리키는 컬럼이 없어서, 연결이 끊기면 아무도 못 찾는
	 * 행으로 남는다. 운영에서 164건이 그렇게 떠 있었고 한 달 동안 아무도 몰랐다. 조용히 쌓이는
	 * 게 가장 나빴으므로 배치가 끝날 때마다 세어 로그로 남긴다.
	 */
	@Query("""
			select count(s) from Scholarship s
			 where not exists (select 1 from RawScholarship r where r.scholarship = s)
			""")
	long countOrphans();
}
