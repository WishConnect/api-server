-- school-merge.sql 되돌리기 (psql 로 실행)
--
--   psql ... -v batch_id=<병합할 때 출력된 번호> -f school-merge-restore.sql
-- 병합 뒤에 사용자나 관리자가 학교를 다시 바꾼 행은 그대로 둔다. 마지막 줄이 ROLLBACK 이라 결과를 본 뒤 COMMIT 으로 바꾼다.

\set ON_ERROR_STOP on
BEGIN;
SET LOCAL lock_timeout = '5s';
SELECT set_config('school_merge.batch_id', :'batch_id', true);

DO $$
DECLARE
    batch   BIGINT := current_setting('school_merge.batch_id')::BIGINT;
    ref     RECORD;
    total_n BIGINT;
    n       BIGINT;
BEGIN
    IF NOT EXISTS (SELECT 1 FROM school_merge_history WHERE batch_id = batch) THEN
        RAISE EXCEPTION '병합 기록이 없다: batch_id=%', batch;
    END IF;

    INSERT INTO school OVERRIDING SYSTEM VALUE
    SELECT (jsonb_populate_record(NULL::school, h.old_row)).*
      FROM school_merge_history h
     WHERE h.batch_id = batch AND h.table_name = 'school' AND h.action = 'DELETE';
    GET DIAGNOSTICS n = ROW_COUNT;
    RAISE NOTICE 'school: %건 복구', n;

    FOR ref IN
        SELECT table_name, column_name, count(*) AS total FROM school_merge_history
         WHERE batch_id = batch AND action = 'UPDATE' GROUP BY 1, 2
    LOOP
        EXECUTE format($q$
            UPDATE %1$I x SET %2$I = h.old_school_id
              FROM school_merge_history h
             WHERE h.batch_id = $1 AND h.action = 'UPDATE' AND h.table_name = %1$L AND h.column_name = %2$L
               AND x.id = h.row_id AND x.%2$I = h.new_school_id
        $q$, ref.table_name, ref.column_name) USING batch;
        GET DIAGNOSTICS n = ROW_COUNT;
        RAISE NOTICE '%.%: 기록 %건 중 %건 복구', ref.table_name, ref.column_name, ref.total, n;
    END LOOP;

    IF to_regclass('scholarship_target_school') IS NOT NULL THEN
        -- 병합 뒤 관리자가 남긴 학교를 뺀 공고는 건드리지 않는다.
        SELECT count(*) INTO total_n FROM school_merge_history
         WHERE batch_id = batch AND action = 'DELETE' AND table_name = 'scholarship_target_school';
        INSERT INTO scholarship_target_school (scholarship_id, school_id)
        SELECT h.row_id, h.old_school_id
          FROM school_merge_history h
          JOIN scholarship_target_school t ON t.scholarship_id = h.row_id AND t.school_id = h.new_school_id
         WHERE h.batch_id = batch AND h.action = 'DELETE' AND h.table_name = 'scholarship_target_school'
        ON CONFLICT DO NOTHING;
        GET DIAGNOSTICS n = ROW_COUNT;
        RAISE NOTICE 'scholarship_target_school: 기록 %건 중 %건 복구', total_n, n;

        DELETE FROM scholarship_target_school t USING school_merge_history h
         WHERE h.batch_id = batch AND h.action = 'INSERT' AND h.table_name = 'scholarship_target_school'
           AND t.scholarship_id = h.row_id AND t.school_id = h.new_school_id;
    END IF;

    -- 같은 번호로 두 번 되돌리지 않도록 기록을 지운다.
    DELETE FROM school_merge_history WHERE batch_id = batch;
END $$;

ROLLBACK; -- 결과를 확인한 뒤 COMMIT 으로 바꾼다.
