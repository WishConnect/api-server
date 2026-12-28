-- 중복 학교 병합 초안 (psql 로 실행)
--
-- 운영에는 적용하지 않은 초안이다. 이름이 비슷하다는 이유로 자동 병합하지 않는다.
--   1. school-duplicates-check.sql 로 후보를 확인한다.
--   2. DB 백업(RDS 스냅샷)을 만든다.
--   3. 아래 "병합할 쌍"에 사람이 직접 적는다. 비어 있으면 아무것도 바꾸지 않고 중단한다.
--   4. 그대로 실행한다. 마지막 줄이 ROLLBACK 이라 결과만 보여주고 되돌린다.
--   5. 건수가 맞으면 마지막 줄을 COMMIT 으로 바꿔 다시 실행하고, 출력된 batch_id 를 적어 둔다.
-- 되돌리기: school-merge-restore.sql 에 batch_id 를 넣는다.
--
-- 이력 테이블 school_merge_history 를 만든다. 엔티티가 없어 ddl-auto: validate 에는 영향이 없다.
-- 관리자 감사 기록(admin_audit_log)의 과거 스냅샷에 적힌 학교 ID 는 바꾸지 않는다.

\set ON_ERROR_STOP on
BEGIN;
SET LOCAL lock_timeout = '5s';

CREATE TEMP TABLE merge_pair (
    duplicate_id   BIGINT PRIMARY KEY,
    duplicate_name TEXT   NOT NULL,
    keep_id        BIGINT NOT NULL,
    keep_name      TEXT   NOT NULL,
    CHECK (duplicate_id <> keep_id)
) ON COMMIT DROP;

-- ===== 병합할 쌍 =====
-- (없앨 학교 ID, 지금 저장된 이름, 남길 학교 ID, 지금 저장된 이름). 이름은 ID 를 잘못 적는 실수를 막으려고 함께 확인한다.
INSERT INTO merge_pair
SELECT * FROM (VALUES
    (NULL::BIGINT, NULL::TEXT, NULL::BIGINT, NULL::TEXT)
    -- , (901, '가상대', 12, '가상대학교')
) AS v(duplicate_id, duplicate_name, keep_id, keep_name)
WHERE num_nonnulls(v.duplicate_id, v.duplicate_name, v.keep_id, v.keep_name) > 0;
-- =====================

-- 1) 검사. 하나라도 어긋나면 전체를 중단한다.
DO $$
DECLARE
    problem TEXT;
BEGIN
    IF NOT EXISTS (SELECT 1 FROM merge_pair) THEN
        RAISE EXCEPTION '병합할 쌍이 없어 중단한다. 바뀐 행은 없다.';
    END IF;

    -- 병합하는 동안 이 학교들을 새로 참조하거나 고치지 못하게 한다.
    PERFORM 1 FROM school
      WHERE id IN (SELECT duplicate_id FROM merge_pair UNION SELECT keep_id FROM merge_pair)
      ORDER BY id FOR UPDATE;

    SELECT string_agg(format('%s→%s', m.duplicate_id, m.keep_id), ', ') INTO problem
      FROM merge_pair m
      LEFT JOIN school d ON d.id = m.duplicate_id
      LEFT JOIN school k ON k.id = m.keep_id
     WHERE d.name IS DISTINCT FROM m.duplicate_name OR k.name IS DISTINCT FROM m.keep_name;
    IF problem IS NOT NULL THEN
        RAISE EXCEPTION '학교가 없거나 적은 이름이 저장된 이름과 다르다: %', problem;
    END IF;

    SELECT string_agg(keep_id::TEXT, ', ') INTO problem
      FROM merge_pair WHERE keep_id IN (SELECT duplicate_id FROM merge_pair);
    IF problem IS NOT NULL THEN
        RAISE EXCEPTION '남길 학교가 없앨 목록에도 있다: %', problem;
    END IF;

    SELECT string_agg(format('%s.%s', c.conrelid::regclass, a.attname), ', ') INTO problem
      FROM pg_constraint c
      JOIN pg_attribute a ON a.attrelid = c.conrelid AND a.attnum = ANY (c.conkey)
     WHERE c.contype = 'f' AND c.confrelid = 'school'::regclass
       AND (c.conrelid::regclass::TEXT, a.attname::TEXT) NOT IN (
           ('user_profile', 'school_id'), ('scholarship', 'school_id'),
           ('scholarship', 'posting_school_id'), ('scholarship_target_school', 'school_id'));
    IF problem IS NOT NULL THEN
        RAISE EXCEPTION '이 스크립트가 모르는 참조가 있다. 옮기는 코드를 먼저 추가한다: %', problem;
    END IF;
END $$;

-- 2) 되돌릴 때 쓰는 기록. row_id 는 바뀐 행의 PK(대상 학교는 scholarship_id)다.
CREATE TABLE IF NOT EXISTS school_merge_history (
    id            BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    batch_id      BIGINT      NOT NULL,
    merged_at     TIMESTAMPTZ NOT NULL DEFAULT now(),
    action        VARCHAR(10) NOT NULL CHECK (action IN ('UPDATE', 'DELETE', 'INSERT')),
    table_name    TEXT        NOT NULL,
    column_name   TEXT        NOT NULL,
    row_id        BIGINT      NOT NULL,
    old_school_id BIGINT,
    new_school_id BIGINT,
    old_row       JSONB
);

-- 3) 실행 전 건수, 이동, 실행 후 확인
DO $$
DECLARE
    batch     BIGINT := txid_current();
    ref       RECORD;
    before_n  BIGINT;
    moved_n   BIGINT;
    left_n    BIGINT;
BEGIN
    RAISE NOTICE 'batch_id = %', batch;

    FOR ref IN
        SELECT t.table_name, t.column_name
          FROM (VALUES ('user_profile', 'school_id'), ('scholarship', 'school_id'),
                       ('scholarship', 'posting_school_id')) AS t(table_name, column_name)
          JOIN information_schema.columns c
            ON c.table_schema = current_schema()
           AND c.table_name = t.table_name AND c.column_name = t.column_name
    LOOP
        EXECUTE format('SELECT count(*) FROM %I x JOIN merge_pair m ON m.duplicate_id = x.%I',
                       ref.table_name, ref.column_name) INTO before_n;
        EXECUTE format($q$
            WITH moved AS (
                UPDATE %1$I x SET %2$I = m.keep_id
                  FROM merge_pair m WHERE x.%2$I = m.duplicate_id
                RETURNING x.id, m.duplicate_id, m.keep_id
            )
            INSERT INTO school_merge_history
                (batch_id, action, table_name, column_name, row_id, old_school_id, new_school_id)
            SELECT $1, 'UPDATE', %1$L, %2$L, id, duplicate_id, keep_id FROM moved
        $q$, ref.table_name, ref.column_name) USING batch;
        GET DIAGNOSTICS moved_n = ROW_COUNT;
        EXECUTE format('SELECT count(*) FROM %I x JOIN merge_pair m ON m.duplicate_id = x.%I',
                       ref.table_name, ref.column_name) INTO left_n;
        RAISE NOTICE '%.%: 실행 전 %건, 옮김 %건, 남음 %건',
            ref.table_name, ref.column_name, before_n, moved_n, left_n;
        IF moved_n <> before_n OR left_n <> 0 THEN
            RAISE EXCEPTION '%.% 건수가 맞지 않아 중단한다.', ref.table_name, ref.column_name;
        END IF;
    END LOOP;

    -- 대상 학교는 (공고, 학교)가 PK 라, 두 학교가 함께 적힌 공고는 하나로 합친다.
    IF to_regclass('scholarship_target_school') IS NOT NULL THEN
        WITH removed AS (
            DELETE FROM scholarship_target_school t
             USING merge_pair m WHERE t.school_id = m.duplicate_id
            RETURNING t.scholarship_id, m.duplicate_id, m.keep_id
        )
        INSERT INTO school_merge_history
            (batch_id, action, table_name, column_name, row_id, old_school_id, new_school_id)
        SELECT batch, 'DELETE', 'scholarship_target_school', 'school_id', scholarship_id, duplicate_id, keep_id
          FROM removed;
        GET DIAGNOSTICS before_n = ROW_COUNT;

        WITH added AS (
            INSERT INTO scholarship_target_school (scholarship_id, school_id)
            SELECT DISTINCT row_id, new_school_id FROM school_merge_history
             WHERE batch_id = batch AND table_name = 'scholarship_target_school' AND action = 'DELETE'
            ON CONFLICT DO NOTHING
            RETURNING scholarship_id, school_id
        )
        INSERT INTO school_merge_history
            (batch_id, action, table_name, column_name, row_id, new_school_id)
        SELECT batch, 'INSERT', 'scholarship_target_school', 'school_id', scholarship_id, school_id FROM added;
        GET DIAGNOSTICS moved_n = ROW_COUNT;
        RAISE NOTICE 'scholarship_target_school: 지움 %건, 새로 연결 %건(나머지는 이미 연결됨)', before_n, moved_n;
    END IF;

    -- 중복 학교를 남겨 두면 다음 입력이 그 이름과 정확히 일치해 다시 연결된다.
    WITH removed AS (
        DELETE FROM school s USING merge_pair m WHERE s.id = m.duplicate_id
        RETURNING s.id, m.keep_id, to_jsonb(s) AS old_row
    )
    INSERT INTO school_merge_history
        (batch_id, action, table_name, column_name, row_id, old_school_id, new_school_id, old_row)
    SELECT batch, 'DELETE', 'school', 'id', id, id, keep_id, old_row FROM removed;
    GET DIAGNOSTICS moved_n = ROW_COUNT;
    IF moved_n <> (SELECT count(*) FROM merge_pair) THEN
        RAISE EXCEPTION '지운 학교 수가 병합할 쌍의 수와 다르다.';
    END IF;
    RAISE NOTICE 'school: %건 삭제', moved_n;
END $$;

-- 4) 결과 요약. 남긴 학교에 지금 연결된 건수다.
SELECT m.duplicate_id, m.keep_id, k.name AS 남긴_학교,
       (SELECT count(*) FROM user_profile p WHERE p.school_id = k.id) AS 프로필수,
       (SELECT count(*) FROM scholarship c WHERE c.school_id = k.id) AS 공고수
  FROM merge_pair m JOIN school k ON k.id = m.keep_id
 ORDER BY m.keep_id, m.duplicate_id;

ROLLBACK; -- 결과를 확인한 뒤 COMMIT 으로 바꾼다.
