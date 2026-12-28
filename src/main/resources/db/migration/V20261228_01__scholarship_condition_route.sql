-- 통합 공고 조건의 전형 구분 저장 (이슈 #226)
-- 운영은 ddl-auto: validate 라 새 앱을 배포하기 전에 적용한다. 컬럼을 더하기만 해서 기존 앱이 켜진 상태에서 먼저 적용해도 된다.
-- 앞선 V20261227_01 을 먼저 적용해야 한다.
-- route_scope: COMMON 모든 전형 공통, ROUTE 한 전형에만, NULL 전형 미확인. 기존 행은 NULL 로 두고 추정해 채우지 않는다.
BEGIN;
SET LOCAL lock_timeout = '5s';

ALTER TABLE scholarship_condition
    ADD COLUMN IF NOT EXISTS route_scope VARCHAR(10),
    ADD COLUMN IF NOT EXISTS route_number INTEGER,
    ADD COLUMN IF NOT EXISTS route_name VARCHAR(200);

ALTER TABLE scholarship_condition DROP CONSTRAINT IF EXISTS scholarship_condition_route_scope_check;
ALTER TABLE scholarship_condition ADD CONSTRAINT scholarship_condition_route_scope_check
    CHECK (route_scope IN ('COMMON', 'ROUTE'));
-- 전형 번호와 이름은 전형별 조건에만 있고, 전형별 조건에는 반드시 있다
ALTER TABLE scholarship_condition DROP CONSTRAINT IF EXISTS scholarship_condition_route_value_check;
ALTER TABLE scholarship_condition ADD CONSTRAINT scholarship_condition_route_value_check
    CHECK (CASE WHEN route_scope = 'ROUTE'
                THEN route_number IS NOT NULL AND route_number >= 1 AND route_name IS NOT NULL
                ELSE route_number IS NULL AND route_name IS NULL END);

COMMIT;


-- 되돌리기 (새 앱을 내린 뒤에만. 관리자가 검수한 전형 구분이 사라진다)
-- BEGIN;
-- ALTER TABLE scholarship_condition
--     DROP CONSTRAINT IF EXISTS scholarship_condition_route_value_check,
--     DROP COLUMN IF EXISTS route_scope, DROP COLUMN IF EXISTS route_number, DROP COLUMN IF EXISTS route_name;
-- COMMIT;
