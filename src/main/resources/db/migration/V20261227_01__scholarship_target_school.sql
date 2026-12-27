-- 장학금 대상 학교와 자격 데이터 상태, 조건 단위 저장 (이슈 #226, 작업 A-1)
-- 운영은 ddl-auto: validate 라 새 앱을 배포하기 전에 적용한다. 컬럼·테이블을 더하기만 해서 기존 앱이 켜진 상태에서 먼저 적용해도 된다.
-- 대상 학교 범위: UNKNOWN 미확인, SPECIFIC 특정 학교, PARTIAL 일부 대학 묶음(예: 서울 소재 대학), NATIONWIDE 전국 대학
-- 기존 school_id 와 value_int 는 새 컬럼으로 옮기지 않는다.
BEGIN;
SET LOCAL lock_timeout = '5s';

-- 1) 공고: 게시 대학, 대상 학교 범위와 근거, 자격 데이터 상태, 잠금
ALTER TABLE scholarship
    ADD COLUMN IF NOT EXISTS posting_school_id BIGINT,
    ADD COLUMN IF NOT EXISTS target_school_scope VARCHAR(20) NOT NULL DEFAULT 'UNKNOWN',
    ADD COLUMN IF NOT EXISTS target_school_evidence TEXT,
    ADD COLUMN IF NOT EXISTS eligibility_data_status VARCHAR(20) NOT NULL DEFAULT 'UNVERIFIED',
    ADD COLUMN IF NOT EXISTS no_restrictions_evidence TEXT,
    ADD COLUMN IF NOT EXISTS eligibility_locked BOOLEAN NOT NULL DEFAULT false;

ALTER TABLE scholarship DROP CONSTRAINT IF EXISTS fk_scholarship_posting_school;
ALTER TABLE scholarship ADD CONSTRAINT fk_scholarship_posting_school
    FOREIGN KEY (posting_school_id) REFERENCES school (id);
ALTER TABLE scholarship DROP CONSTRAINT IF EXISTS scholarship_target_school_scope_check;
ALTER TABLE scholarship ADD CONSTRAINT scholarship_target_school_scope_check
    CHECK (target_school_scope IN ('UNKNOWN', 'SPECIFIC', 'PARTIAL', 'NATIONWIDE'));
ALTER TABLE scholarship DROP CONSTRAINT IF EXISTS scholarship_eligibility_data_status_check;
ALTER TABLE scholarship ADD CONSTRAINT scholarship_eligibility_data_status_check
    CHECK (eligibility_data_status IN ('UNVERIFIED', 'EXTRACTED', 'NO_RESTRICTIONS', 'REVIEW_REQUIRED'));

-- 2) 대상 학교 목록 (여러 곳 가능)
CREATE TABLE IF NOT EXISTS scholarship_target_school (
    scholarship_id BIGINT NOT NULL REFERENCES scholarship (id) ON DELETE CASCADE,
    school_id      BIGINT NOT NULL REFERENCES school (id),
    PRIMARY KEY (scholarship_id, school_id)
);
CREATE INDEX IF NOT EXISTS idx_scholarship_target_school_school
    ON scholarship_target_school (school_id);

-- 3) 조건: 단위와 비교 기준. criterion_status 가 NULL 이면 기존 행(단위 미확인)
ALTER TABLE scholarship_condition
    ADD COLUMN IF NOT EXISTS criterion_status VARCHAR(20),
    ADD COLUMN IF NOT EXISTS metric VARCHAR(20),
    ADD COLUMN IF NOT EXISTS academic_period VARCHAR(20),
    ADD COLUMN IF NOT EXISTS gpa_scale NUMERIC(4, 2),
    ADD COLUMN IF NOT EXISTS residence_subject VARCHAR(20),
    ADD COLUMN IF NOT EXISTS residence_basis VARCHAR(20),
    ADD COLUMN IF NOT EXISTS residence_min_months INTEGER,
    ADD COLUMN IF NOT EXISTS residence_since DATE;

ALTER TABLE scholarship_condition DROP CONSTRAINT IF EXISTS scholarship_condition_criterion_status_check;
ALTER TABLE scholarship_condition ADD CONSTRAINT scholarship_condition_criterion_status_check
    CHECK (criterion_status IN ('STRUCTURED', 'UNSUPPORTED'));
ALTER TABLE scholarship_condition DROP CONSTRAINT IF EXISTS scholarship_condition_metric_check;
ALTER TABLE scholarship_condition ADD CONSTRAINT scholarship_condition_metric_check
    CHECK (metric IN ('GPA', 'EARNED_CREDITS', 'PERCENTILE', 'GRADE_YEAR', 'SEMESTER', 'INCOME_BRACKET'));
ALTER TABLE scholarship_condition DROP CONSTRAINT IF EXISTS scholarship_condition_academic_period_check;
ALTER TABLE scholarship_condition ADD CONSTRAINT scholarship_condition_academic_period_check
    CHECK (academic_period IN ('PREVIOUS_SEMESTER', 'CUMULATIVE'));
ALTER TABLE scholarship_condition DROP CONSTRAINT IF EXISTS scholarship_condition_residence_subject_check;
ALTER TABLE scholarship_condition ADD CONSTRAINT scholarship_condition_residence_subject_check
    CHECK (residence_subject IN ('APPLICANT', 'GUARDIAN'));
ALTER TABLE scholarship_condition DROP CONSTRAINT IF EXISTS scholarship_condition_residence_basis_check;
ALTER TABLE scholarship_condition ADD CONSTRAINT scholarship_condition_residence_basis_check
    CHECK (residence_basis IN ('REGISTERED_ADDRESS', 'RESIDENCE', 'ORIGIN'));
-- 새 형식으로 저장한 수치에는 반드시 단위가 있다
ALTER TABLE scholarship_condition DROP CONSTRAINT IF EXISTS scholarship_condition_value_unit_check;
ALTER TABLE scholarship_condition ADD CONSTRAINT scholarship_condition_value_unit_check
    CHECK (criterion_status IS NULL OR value_int IS NULL OR metric IS NOT NULL);

COMMIT;


-- 되돌리기 (새 앱을 내린 뒤에만. 저장된 대상 학교·단위·잠금이 사라진다)
-- BEGIN;
-- DROP TABLE IF EXISTS scholarship_target_school;
-- ALTER TABLE scholarship
--     DROP COLUMN IF EXISTS posting_school_id, DROP COLUMN IF EXISTS target_school_scope,
--     DROP COLUMN IF EXISTS target_school_evidence, DROP COLUMN IF EXISTS eligibility_data_status,
--     DROP COLUMN IF EXISTS no_restrictions_evidence, DROP COLUMN IF EXISTS eligibility_locked;
-- ALTER TABLE scholarship_condition
--     DROP CONSTRAINT IF EXISTS scholarship_condition_value_unit_check,
--     DROP COLUMN IF EXISTS criterion_status, DROP COLUMN IF EXISTS metric,
--     DROP COLUMN IF EXISTS academic_period, DROP COLUMN IF EXISTS gpa_scale,
--     DROP COLUMN IF EXISTS residence_subject, DROP COLUMN IF EXISTS residence_basis,
--     DROP COLUMN IF EXISTS residence_min_months, DROP COLUMN IF EXISTS residence_since;
-- COMMIT;
