-- 학교 중복 후보 조회 (읽기 전용, psql 로 실행)
--
-- 회원은 건수만 센다. 이름·이메일·회원 ID 는 조회하지 않는다.
-- 같은 묶음에 나왔다고 같은 학교라는 뜻은 아니다. 병합할 쌍은 사람이 확인해서 school-merge.sql 에 적는다.

\set ON_ERROR_STOP on
BEGIN READ ONLY;

SELECT to_regclass('scholarship_target_school') IS NOT NULL AS has_target_school \gset

-- 1) 이름 표기만 다른 학교 묶음. 정규화 규칙은 SchoolResolver.normalize 와 같다.
\echo '== 1) 표기만 다른 학교'
WITH named AS (
    SELECT s.*,
           regexp_replace(
               regexp_replace(regexp_replace(s.name, '\s+', '', 'g'), '^(국립|공립|사립)', ''),
               '(대학교|대학)$', '대') AS name_key
      FROM school s
)
SELECT n.name_key AS 묶음, n.id, n.name AS 이름, r.name AS 지역, n.school_type AS 유형, n.created_at AS 생성일,
       (SELECT count(*) FROM user_profile p WHERE p.school_id = n.id) AS 프로필수,
       (SELECT count(*) FROM scholarship c WHERE c.school_id = n.id) AS 공고수
  FROM named n
  LEFT JOIN region r ON r.id = n.region_id
 WHERE n.name_key IN (SELECT name_key FROM named GROUP BY name_key HAVING count(*) > 1)
 ORDER BY n.name_key, n.id;

-- 2) 직접 입력으로 생긴 것으로 보이는 학교. 대학알리미 동기화는 지역과 유형을 함께 채운다.
--    줄임말("서울여대")처럼 1)에서 묶이지 않는 중복은 여기서 찾는다.
\echo '== 2) 지역과 유형이 모두 빈 학교'
SELECT s.id, s.name AS 이름, s.created_at AS 생성일,
       (SELECT count(*) FROM user_profile p WHERE p.school_id = s.id) AS 프로필수,
       (SELECT count(*) FROM scholarship c WHERE c.school_id = s.id) AS 공고수
  FROM school s
 WHERE s.region_id IS NULL AND NULLIF(btrim(s.school_type), '') IS NULL
 ORDER BY s.name, s.id;

-- 3) 게시 대학·대상 학교 연결 건수. V20261227_01 을 적용한 DB 에서만 조회한다.
\if :has_target_school
\echo '== 3) 게시 대학과 대상 학교 연결'
SELECT s.id, s.name AS 이름,
       (SELECT count(*) FROM scholarship c WHERE c.posting_school_id = s.id) AS 게시대학수,
       (SELECT count(*) FROM scholarship_target_school t WHERE t.school_id = s.id) AS 대상학교수
  FROM school s
 WHERE EXISTS (SELECT 1 FROM scholarship c WHERE c.posting_school_id = s.id)
    OR EXISTS (SELECT 1 FROM scholarship_target_school t WHERE t.school_id = s.id)
 ORDER BY s.name, s.id;
\endif

-- 4) school 을 참조하는 FK 전체. school-merge.sql 이 옮기는 컬럼과 같은지 확인한다.
\echo '== 4) school 을 참조하는 FK'
SELECT c.conrelid::regclass AS 테이블, a.attname AS 컬럼, c.conname AS 제약
  FROM pg_constraint c
  JOIN pg_attribute a ON a.attrelid = c.conrelid AND a.attnum = ANY (c.conkey)
 WHERE c.contype = 'f' AND c.confrelid = 'school'::regclass
 ORDER BY 1, 2;

-- 5) 학교 이름에 유일 제약이 있는지. 없으면 동시 요청이 같은 이름을 두 번 저장할 수 있다.
\echo '== 5) school 인덱스'
SELECT indexname AS 인덱스, indexdef AS 정의 FROM pg_indexes
 WHERE schemaname = current_schema() AND tablename = 'school' ORDER BY 1;

ROLLBACK;
