# 맞춤 장학금 자격 데이터와 판정 계약 v1

공고에서 추출한 자격을 `EligibilityCriteria`로 전달하고, 한 사용자에 대한 판정은 `EligibilityDecision`으로 전달합니다. 이 문서와 Java 타입은 백엔드 모듈 간 계약입니다. HTTP 응답과 DB 저장 형식은 해당 기능을 연결하는 작업에서 다룹니다.

## 담당별 입력과 출력

| 담당 | 입력 | 출력 |
| --- | --- | --- |
| 1. 파싱·데이터 보정 | 공고 원문과 첨부, 학교·전공 등 기준 데이터 | `EligibilityCriteria` |
| 2. 개별 조건 판정 | `Condition`과 사용자 프로필 | `ConditionJudgement` |
| 3. 최종 자격·API | `EligibilityCriteria`와 `ConditionJudgement` 목록 | `EligibilityDecision`, 목록·상세·건수에 사용할 상태 |
| 4. 순위·문구 | `EligibilityDecision`과 같은 공고의 `EligibilityCriteria` | 추천 순위와 추천 문구 |

## 담당 1이 전달하는 자격 데이터

### 추출 상태

| `dataStatus` | 의미 |
| --- | --- |
| `UNVERIFIED` | 이전 데이터 등 원문을 아직 검증하지 않은 경우 |
| `EXTRACTED` | 확인한 원문에서 필수 조건과 조건 관계를 표현한 경우. 개별 조건은 자동 대조에 필요한 정보가 없어도 목록에 남깁니다. |
| `NO_RESTRICTIONS` | 공고가 지원 자격 제한이 없음을 명시하고, 필수 조건과 모순되지 않는 경우. 우대 조건은 포함할 수 있습니다. |
| `REVIEW_REQUIRED` | 본문·첨부 일부를 읽지 못했거나 조건의 범위·전형 관계를 확인할 수 없는 경우. 변경된 원문을 재검증하기 전에도 적용합니다. |

빈 조건 목록의 기본 상태는 `UNVERIFIED`입니다. 명시적으로 제한이 없다는 근거를 확인했을 때만 `NO_RESTRICTIONS`를 사용하고, 해당 인용을 `noRestrictionsEvidence`에 남깁니다. `EXTRACTED`에는 공통 조건 또는 지원 경로에 필수 조건이 하나 이상 있어야 합니다. 모델이 빈 배열을 반환하거나 원문에 첨부 참조만 있는 경우는 `REVIEW_REQUIRED`입니다.

### 조건 단위와 근거

- **식별자** · `conditionId`와 `routeId`는 한 공고의 자격 스냅샷 안에서 각각 유일합니다. 담당 2~4는 같은 스냅샷의 식별자를 사용합니다. 재처리로 조건이나 전형이 달라지면 그 결과를 새 스냅샷으로 판정합니다.
- **필수·우대** · `REQUIRED`는 최종 자격에 반영하고 `PREFERRED`는 순위에만 반영합니다. `FINANCIAL_AID_TYPE`은 `PREFERRED`로 전달합니다.
- **원문** · 새로 확인한 조건에는 `evidence.quote`에 원문 인용과 `evidence.sourceUrl`에 확인한 공고 또는 첨부 URL을 기록합니다. 원문을 확인하지 못한 기존 행은 `UNVERIFIED`로 공급하며 누락된 근거는 `null`로 둡니다.
- **수치** · `GPA`, `EARNED_CREDITS`, `PERCENTILE`, 학년, 학기, 지원구간을 별개 단위로 전달합니다. 평점에는 `academicPeriod`와 `gpaScale`을 함께 전달합니다. 이수학점과 백분위는 공고에서 기준 학기를 명시했을 때 `academicPeriod`를 전달합니다. `GPA`의 학기나 만점이 없거나 프로필에서 확인할 수 없으면 자동 대조 시 `UNKNOWN`입니다. 평점은 3.0처럼 원래 척도의 소수로 전달합니다. 백분위는 0~100, 학년·학기·지원구간은 정수입니다. 서로 다른 평점 만점 체계는 담당 2가 합의된 환산 기준을 적용할 수 있을 때 평가합니다. `BETWEEN`은 양 끝을 포함하고 `GT`와 `LT`는 엄격 비교입니다.
- **평가 유형** · 자동 판정은 `criterion`의 구체 타입과 기준으로 분기합니다. 예를 들어 `ACADEMIC_CRITERIA`라는 분류에는 여러 수치 기준이 들어가므로 `Numeric.metric`을 확인합니다.
- **대상과 제외** · `Target.key`는 학교·전공·지역 마스터 ID의 십진 문자열 또는 계열·재학 상태 등 코드입니다. `type`이 키의 종류를 결정합니다. 운영기관이나 게시 대학에서 지원 대상 학교를 추정하지 않습니다. 해석하지 못한 이름은 `sourceLabel`에 보존하고 키는 `null`로 둡니다. 대상 목록은 하나라도 일치하는지 대조합니다. 일치가 확정된 대상 없이 미해석 항목이 남으면 결과는 `UNKNOWN`입니다. `EXCLUDED`는 확인된 일치에 `MISMATCH`를 반환합니다.
- **거주 요건** · 지역 목록 안에서는 하나를 충족하면 됩니다. 주체, 주소 기준, 지역, 기간은 같은 사람에게 함께 적용합니다. 연속 개월 수는 판정 시점 기준입니다. `minMonths`는 연속 거주 개월 수이며 `continuousSince`는 연속 거주 시작일이 이 날짜와 같거나 앞서야 한다는 기준입니다. 기준일이나 연속 여부를 비교할 정보가 없으면 `UNKNOWN`입니다. 원문이 거주 기간·기준일 요건을 명시한 경우 의미를 생략해 현재 주소만으로 충족 처리하지 않습니다.
- **자동 대조가 어려운 조건** · 인용은 확인했지만 자동 판정할 수 없는 자격은 `Manual(UNSUPPORTED_CONDITION)`으로 저장합니다. 기존 행의 원문 근거를 확인하지 못한 경우에는 `Manual(SOURCE_UNVERIFIED)`를 사용합니다. 자동 판정이 가능한 유형이라도 다른 단위나 조건으로 해석하지 않습니다.

### 여러 전형이 있는 공고

`commonConditions`는 모든 전형에 적용됩니다. `routes`의 각 전형은 독립적으로 지원할 수 있는 경로를 뜻하고, 경로마다 필수 조건이 하나 이상 있어야 합니다. 각 경로 안의 필수 조건은 모두 충족해야 하며, 경로가 여러 개면 그중 하나를 충족하면 됩니다. 전형이 하나이거나 별도 경로 구분이 없으면 조건은 `commonConditions`에 두고 `routes`는 비웁니다.

v1은 **공통 필수 조건 AND (전형 A OR 전형 B …)**를 지원합니다. 원문의 조합을 이 형태로 안전하게 표현할 수 없으면 `REVIEW_REQUIRED`로 두고, 확인 가능한 조건과 근거를 넘깁니다. 빈 목록을 지원 가능한 전형으로 만들지 않습니다.

## 담당 2~4의 판정 규칙

1. 담당 2는 동일 스냅샷의 조건마다 `conditionId`로 결과를 반환합니다. 현재 정보로 조건 충족을 입증하면 `MATCH`, 불충족을 입증하면 `MISMATCH`, 그 외에는 `UNKNOWN`입니다. `UNKNOWN`에만 사유를 넣습니다. 프로필 값이 없으면 `MISSING_PROFILE`, 원문·대상 키가 미확인이면 `SOURCE_UNVERIFIED`, 자동 평가가 지원되지 않으면 `UNSUPPORTED_CONDITION`입니다.
2. 담당 3은 `UNVERIFIED`와 `REVIEW_REQUIRED` 공고를 `NEEDS_VERIFICATION`으로 처리합니다. 이 경우 기존 조건에 대한 판정은 설명에 사용할 수 있습니다. `NO_RESTRICTIONS`는 `ELIGIBLE`입니다. `EXTRACTED`는 공통 필수와 전형의 결합 결과를 사용합니다. 필수 AND 묶음은 불충족 하나가 있으면 불충족, 전부 충족이면 충족, 나머지는 확인 필요입니다. 전형 OR는 충족 경로가 하나 이상이면 충족, 모든 경로가 불충족이면 불충족, 나머지는 확인 필요입니다. 전형 목록이 비어 있으면 공통 필수만 적용합니다. 누락된 조건 판정은 확인 필요로 봅니다.
3. 최종 상태는 `ELIGIBLE`(지원 가능), `NEEDS_VERIFICATION`(자격 확인 필요), `INELIGIBLE`(조건 미충족)입니다. `matchedRouteIds`에는 전형 자체의 필수 조건을 모두 충족한 경로를 전달합니다. 공통 필수와 원문 검증 상태는 최종 상태 계산에 반영합니다.
4. 담당 4는 `ELIGIBLE`만 확정 추천 후보로 사용합니다. 담당 3은 같은 상태를 지원 가능 건수에 반영합니다. `NEEDS_VERIFICATION`은 탐색할 수 있게 두고, 자격이 확인되었다는 점수 설명이나 문구를 붙이지 않습니다. 전형별 우대는 실제로 충족한 경로에서 평가합니다. 큐레이팅·상세·홈·달력은 같은 자격 상태를 사용합니다. 모집 마감과 노출 가능 여부는 각 화면의 별도 조건입니다.

HTTP 연동 시 기존 `eligible`을 함께 제공해야 하는 화면에서는 `ELIGIBLE`만 `eligible=true`로 반환하고, 클라이언트가 세 상태를 구별할 수 있도록 `eligibilityStatus`를 전달합니다. 전환 시점은 해당 API를 연동하는 PR에서 정합니다.

## 공통 검증 예시

| 예시 | 담당 1이 공급하는 조건 | 담당 2가 반환할 결과 | 담당 3·4의 기대 동작 |
| --- | --- | --- | --- |
| **평점 충족, 이수학점 미입력** | `EXTRACTED`, 필수 `GPA GTE 3.0`(직전학기, 4.5 만점)과 별개 필수 `EARNED_CREDITS GTE 12`(직전학기) | 직전학기 평점 3.50/4.5이면 평점은 `MATCH`. 이수학점 정보가 없으면 이수학점은 `UNKNOWN / MISSING_PROFILE`. | `NEEDS_VERIFICATION`. 탐색 가능, 확정 추천·지원 가능 건수 제외. 4.5 만점을 최저 평점으로 사용하지 않습니다. |
| **전형 둘 중 하나 충족** | `EXTRACTED`, 공통 필수 3구간 이하. 전형 A는 한국외대 소속, 전형 B는 건국대 소속 | 건국대 2구간인 사람은 공통 `MATCH`, A `MISMATCH`, B `MATCH` | `ELIGIBLE`, `matchedRouteIds=[B]`. 전형 A의 불충족은 전형 B의 지원을 막지 않습니다. |
| **우대만 불일치** | `EXTRACTED`, 필수 평점 3.0 이상(직전학기, 4.5 만점), 우대 서울 주민등록 주소 | 직전 3.50/4.5이고 서울 밖에 주민등록한 사람은 평점 `MATCH`, 지역 우대 `MISMATCH` | `ELIGIBLE`. 지원 가능 건수에 포함하고 지역 우대 가점은 부여하지 않습니다. |
| **빈 조건 목록** | 명시적 제한 없음은 `NO_RESTRICTIONS`, 첨부를 못 읽어 조건이 비면 `REVIEW_REQUIRED` | 조건별 판정은 없음 | 각각 `ELIGIBLE`, `NEEDS_VERIFICATION`. |
| **대체 경로 일부 확인 불가** | `EXTRACTED`, 공통 필수 충족. 전형 A와 B 각각 필수 하나 | A가 `MISMATCH`, B가 `UNKNOWN` | `NEEDS_VERIFICATION`. A와 B 모두 `MISMATCH`인 경우는 `INELIGIBLE`. |
