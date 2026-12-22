# Code Analyzer 리뷰 API와 PR 리뷰 봇 설계 초안

최초 설계 기준은 `ae9b660`의 0.2.0이다. 1절은 당시 동작이며 2절부터는 설계 당시의 제안이다. 아래 구현 기록을 우선한다.

### 2~3단계 구현 기록

- **①·②** 루트의 실행 JAR, JitPack 좌표, Java 8 호환성을 보존하기 위해 B안으로 시작했다. `review-api`는 독립 POM과 Java 17, Spring Boot 4.1을 사용한다. 루트에서 `mvn install` 뒤 서비스를 빌드한다.
- **③·④** 설정은 `.codeanalyzer.json`을 채택했다. 서비스는 요청의 `options.config`만 읽는다. 변경 범위에 patch가 없으면 해당 파일은 `missing_patch`로 표시하며 잘못된 hunk는 400을 반환한다. 클라이언트는 같은 head에서 파일과 patch를 준비해야 한다.
- **⑤** 기본 동기 처리 범위는 5개 파일, 본문 128 KiB 이하이다. 슬롯이 없거나 이 기준을 초과하면 비동기로 처리한다. 분석마다 별도 JVM을 실행해 시간 초과 시 종료한다. 이 방식은 실행 격리와 시간 제한을 위해 JVM 시작 비용을 감수한다.
- **⑥** 작업 상태와 암호화된 입력을 한 번에 등록하고 별도 메시지 브로커를 배포하지 않아도 되도록 PostgreSQL 큐를 사용한다. `FOR UPDATE SKIP LOCKED`로 작업을 선점하고 원자적으로 실행 횟수와 점유 기한을 갱신한다. 분석 중에는 DB 잠금을 유지하지 않는다. 비동기 작업의 일시적 프로세스 오류와 점유 만료는 최초 시도 포함 최대 3회까지 처리한다. 동기 작업은 원문이 없어 재시작 시 재제출이 필요하다.
- 비동기 입력은 작업 ID를 인증 데이터로 사용해 AES-GCM으로 암호화한다. 종료 시 제거하고 기본 5분이 지나면 대기·실행 중이라도 만료 처리한다. 결과는 기본 7일, 키별 분당 사용량은 30일간 보관한다. 원문이 포함될 수 있는 동적 메시지는 고정된 규칙 설명으로 대체한다.

### 4단계 구현 기록

- **⑦** 요청의 기본값은 `off`다. 로컬 Compose는 Ollama만 연결하고 클라우드 키와 Webhook을 비활성화한다. 클라우드는 별도 서비스 설정에서 호출자 키 해시를 명시한 경우에만 허용한다. 로컬 장애 시 클라우드로 우회하지 않는다.
- **⑧** 규칙을 먼저 분석하고 LLM은 지원 언어의 변경 범위만 비동기로 검토한다. `source`와 심각도 집계를 구분하며 기본 실패 조건과 SARIF에는 규칙만 반영한다. API 요청의 설정으로 LLM 차단 정책을 바꿀 수 없다.
- 입력은 메모리에서 마스킹하고 모델 호출 직전에는 DB에서 원본을 지운다. 외부 호출 도중 프로세스가 종료되면 비용 중복을 피하기 위해 해당 작업을 자동 재실행하지 않는다. 응답 스키마 오류만 한 번 재시도한다. 월별 사용량은 PostgreSQL에서 선예약 후 정산한다.
- [실행 방법](../README.md)과 [HTTP 계약](../review-api/src/main/resources/static/openapi.yaml)을 참고한다.

### 5단계 구현 기록

- [Action과 사용법](pr-review-action.md) 및 [워크플로](../.github/workflows/code-review.yml)를 추가했다. 기준 브랜치의 설정과 신뢰한 분석기를 사용한다. 포크와 Dependabot은 로컬 검사만 수행한다.
- 규칙 실패 기준은 Action 입력, 기준 브랜치 설정, 기본 HIGH 순서로 정한다. 분석 결과 보관 뒤 체크를 실패시키며 댓글 게시와 SARIF 업로드 권한을 분리한다. AI 의견은 서버의 별도 차단 정책이 있을 때만 실패에 반영한다.
- 실제 CLI와 임시 Git 저장소로 변경 줄과 재푸시를 검증하고 GitHub 댓글·SARIF 요청은 모의 API로 검증했다. 실제 GitHub 저장소 게시 여부는 별도로 확인해야 한다.

### 6단계 구현 기록

- [GitHub App 운영 안내](github-app.md)와 [코드·개인정보 처리 방침](github-app-privacy.md)을 추가했다. 서명 검증을 통과한 PR 이벤트를 PostgreSQL에 등록하고, 설치와 저장소 단위로 정책과 결과를 분리한다.
- `review-api` 내부에서 기존 대기열과 분석 파이프라인을 사용한다. 저장소별 설정은 base SHA의 `.codeanalyzer.yml`에서 읽는다. 최신 SHA를 다시 확인한 후 Check Run과 PR 댓글을 게시한다. App은 Action의 요약 댓글 대신 Check Run을 사용한다.
- 통합 테스트는 임시 PostgreSQL, 실제 규칙 분석기와 모의 GitHub·모델 서버로 실행한다. 실제 App 등록과 설치 저장소에서의 검증은 별도다.

### 7단계 구현 기록

- [정확도 보고서](evaluation.md)는 공개 정답 데이터, 자체 회귀 예제, 대형 라이브러리의 지적 건수와 AI 리뷰 측정을 구분한다. [실행 방법](../tools/evaluation/README.md)과 [기준선](../tools/evaluation/baseline.json)을 함께 관리한다.
- 테스트 전용 `PromptTrial`이 합성 PR을 기존 분석기와 로컬 AI 파이프라인에 전달한다. 운영 프롬프트, DB, PR 게시 정책은 변경하지 않는다.
- [회귀 검사](../.github/workflows/evaluation.yml)는 이전 기준선과 비교한다. SQL 검사를 제거한 임시 클래스에서 같은 평가 명령이 종료 코드 1로 실패하는지 테스트한다.

### 8단계 구현 기록

- [운영 Compose](../compose.prod.yml)에서 API와 워커의 CPU·메모리·프로세스 한도를 지정한다. 제출 동시성, JSON 구조와 소스 중첩을 제한한다. [운영 안내서](operations.md)에 설정, 보존 정책, 장애 확인 순서와 복구 절차를 기록했다.
- `GET /v1/metrics`는 전용 키로만 HTTP·작업·월별 모델 사용량 집계를 제공한다. 운영 환경에서는 비동기 작업 인수 시 암호문을 지우고 원본이 없는 작업은 재시도하지 않는다.
- [운영 CI](../.github/workflows/operations.yml)에 PR 의존성 검사, 임시 PostgreSQL 통합 테스트와 [격리된 Compose 검증](../tools/check-production.py)을 연결했다.

**목표**는 개발자가 PR에서 문제의 위치와 근거, 수정 방법을 보고 직접 판단할 수 있게 하는 것이다. 여러 파일의 변경을 같은 API로 검토하고, 한 저장소에서는 Action으로 시작해 다른 저장소에는 App을 설치해 적용한다. AI 리뷰는 LLM이 변경 코드를 읽고 개선점을 제안하는 기능이다. 작성자 추정과 AI 작성 여부 판정은 범위에서 제외한다.

## 1. 현재 구조와 한계

[`CodeAnalyzer`](../src/main/java/io/github/kkami121/codeanalyzer/CodeAnalyzer.java)가 공개 진입점이다. [`Analyzer.analyze`](../src/main/java/io/github/kkami121/codeanalyzer/analysis/Analyzer.java)의 실제 호출 순서는 다음과 같다. 지표는 구문 트리에 의존하지 않아 파서보다 먼저 계산된다.

```text
SourceFile → Language.lexer().tokenize → LexResult → MetricsCalculator → CodeMetrics
                                         │                                │
                                         └─ Java·Python → SyntaxTree.parse │
                                                            ↓             ↓
                                                     RuleContext ← 파일·지표
                                                            ↓
                                             QualityRules → SecurityRules
                                                            ↓
                                        중복 제거 → 억제 적용 → 정렬 → 구조·스타일 집계
                                                            ↓
                                                       AnalysisReport
그 밖의 등록 언어 → 지표와 빈 발견 목록을 담은 AnalysisReport (rulesApplied=false)
```

| 구성 요소 | 현재 책임과 리뷰 설계에 미치는 영향 |
|---|---|
| `SourceFile`, `Language`, 각 `Lexer` | 파일명·내용·언어를 받고 토큰, 주석, 어휘 오류를 만든다. 문자열만 넘기는 분석 오버로드는 이름이 `<source>`이므로 PR에서는 저장소 상대 경로를 명시해야 한다. |
| `MetricsCalculator`, `IndentStructureAnalyzer`, `BraceStructureAnalyzer` | 들여쓰기나 중괄호로 함수 범위를 추정하고 줄 수, 순환 복잡도, 중첩 깊이, Halstead 지표와 난이도를 계산한다. |
| `SyntaxTree`, `JavaSyntaxParser`, `PythonSyntaxParser` | Java·Python만 재귀 하강 방식으로 구문 트리와 오류 목록을 만든다. 오류 문장은 검사에서 빠질 수 있다. JS·JSX·TS·TSX·XML·Decaf에는 이 단계와 규칙 검사가 없다. |
| `RuleContext` | 부모 노드, import 별칭과 함수·바깥 범위의 대입을 색인한다. 타입과 심벌을 완전히 해석하거나 함수 호출·파일 경계를 넘어 데이터 흐름을 추적하지 않는다. |
| `QualityRules`, `SecurityRules` | 서로 다른 규칙 ID가 각각 14개와 15개다. 품질 규칙에는 복잡도·중복 코드, 보안 규칙에는 SQL 조립·비밀값 등이 있다. 같은 규칙도 문맥에 따라 심각도가 달라진다. |
| `Analyzer`, `AnalysisReport` | 파일 내 규칙 ID·시작 줄·열로 중복을 제거한다. 시작 줄의 `noqa`, `nosec`, `NOSONAR`, `codeanalyzer: ignore` 주석을 적용하고 위치순, 같은 위치에서는 심각도 내림차순으로 정렬한다. 결과에 지표, 구조, 스타일, 구문 오류, 발견 목록을 담는다. |

[`Finding`](../src/main/java/io/github/kkami121/codeanalyzer/analysis/Finding.java)에는 `ruleId, category, severity, cwe, message, line, column, endLine`이 있다. [`JsonMapper`](../src/main/java/io/github/kkami121/codeanalyzer/json/JsonMapper.java)는 ID를 `rule`로 쓰고 발견 항목의 `endLine`은 내보내지 않는다. 토큰과 노드에는 이미 끝 열이 있다. 이 차이를 해소해야 여러 줄에 걸친 문제를 PR에 정확히 표시할 수 있다.

- [CLI](../src/main/java/io/github/kkami121/codeanalyzer/Main.java)는 여러 파일을 순차 분석한다. 출력은 text 또는 JSON이며 `--fail-on` 이상이면 종료 코드 1이다. diff와 SARIF는 지원하지 않는다.
- [기존 서버](../src/main/java/io/github/kkami121/codeanalyzer/server/AnalyzerServer.java)는 JDK HttpServer로 GET `/health`, `/languages`와 POST `/tokenize`, `/metrics`, `/analyze`, `/clones`, `/similarity`를 제공한다. `/analyze`는 파일 하나만 받는다. 본문 제한은 1 MiB이고 200개 제한은 `/clones`에만 적용된다. 인증과 요청 수 제한이 없고 CORS는 `*`이다. 기존 서버는 로컬 용도로 유지한다.
- [현재 빌드](../pom.xml)는 Java 8 호환 단일 실행 JAR이다. JUnit 5는 테스트 전용이며 런타임 의존성은 없다. [Dockerfile](../Dockerfile)은 JDK 17과 Maven 3.9.9로 검증하고 UID 10001로 실행한다. [Compose](../docker-compose.yml)는 로컬 포트와 읽기 전용 파일 시스템을 사용한다.

## 2. 목표 흐름과 우선순위

```text
PR 이벤트 → Action 또는 App → PR의 공통 조상과 head 사이 diff + head 파일 전체
  ├─ local → 고정된 CLI 이미지 → 파일 전체 규칙 분석 → 변경 줄 필터 ──────────┐
  └─ api → POST /v1/reviews → 인증·정책·크기 검증 → 즉시 실행 또는 큐       │
               → 파일 전체 규칙 분석 → 변경 줄 필터 → 선택적 LLM 리뷰        │
               → 응답 검증 → 출처를 유지하며 병합 → 저장 → 조회 또는 알림 ──┤
                                                                          ↓
                           최신 head 확인 → PR 줄 코멘트·요약·체크 / SARIF 업로드
```

| 우선순위 | 필요한 기능 | 먼저 해결할 이유 |
|---|---|---|
| P0 · 2단계 | 끝 위치, fingerprint, 29개 규칙 설명·수정 가이드, 설정, diff 필터, SARIF 2.1.0 | CLI와 서비스가 동일한 위치·심각도·중복 판단을 사용해야 한다. |
| P0 · 3단계 | 다중 파일 API, 인증·권한·요청 수 제한, 입력·시간 상한, 비동기 큐, 결과 보존·삭제 | 신뢰할 수 없는 코드가 들어오므로 외부 호출을 허용하기 전부터 적용한다. |
| P1 · 4~5단계 | 선택적 LLM 검토와 GitHub Action | 먼저 규칙 결과를 보존하고 AI 제안을 구분한다. 로컬 모드는 서비스 장애나 키 부재의 영향을 받지 않는다. |
| P2 · 6~8단계 | GitHub App, 평가 자동화, 운영 검증 | 여러 저장소의 권한과 데이터를 격리하고, 회귀 및 장애 대응을 검증한 뒤 사내 배포를 확대한다. |

JS·TS·React 전용 파서와 규칙, 함수·파일 간 데이터 흐름 분석은 별도 후속 과제다. 미검사 비율과 실제 누락 사례를 근거로 우선순위를 정한다.

## 3. 모듈과 서비스 기술 선택

### 결정 필요 ① Maven 구조와 기존 배포 호환성

| 선택지 | 장점 | 비용과 대책 |
|---|---|---|
| A. 상위 POM 아래 `core`, `cli`, `review-api`로 분리 | 단일 빌드에서 코어 버전과 통합 테스트를 맞추고 의존성 방향을 검사하기 쉽다. | 루트 JAR이 POM으로 바뀌므로 JitPack 좌표, JAR 경로, Docker 복사 단계와 기존 사용자 빌드가 깨질 수 있다. |
| B. 루트 JAR 유지, `review-api`에 독립 POM 사용 | 기존 라이브러리·CLI 배포를 건드리지 않고 서비스를 추가할 수 있다. | 서비스 빌드 전에 코어를 설치하거나 배포해야 한다. 버전 불일치와 CLI 의존 경계를 별도 검사해야 한다. |

**추천**은 2단계까지 현 구조를 유지하고 3단계 시작 시 A로 전환하는 것이다. 기존 JitPack 좌표로 샘플 소비자 빌드, `java -jar`와 `serve`, Docker CLI 실행을 먼저 검증한다. 호환 배포물을 제공하기 어렵다면 B로 시작하고 전환 방법을 문서화한다.

- `core`는 Java 8, 런타임 의존성 0개를 유지한다. 기존 패키지와 공개 API, 기존 `AnalyzerServer`를 보존한다. diff·규칙 카탈로그·SARIF 작성은 여기서 공유한다.
- `cli → core`는 Java 8로 유지한다. `Main`과 옵션 처리, 종료 코드, 실행 JAR 패키징을 담당한다. 기존 서버는 `serve`가 시작한다.
- `review-api → core`는 Java 17로 빌드한다. CLI 프로세스나 기존 HTTP 서버를 경유하지 않는다. 서비스 프레임워크, DB 드라이버, LLM과 GitHub 연동은 이 모듈에만 둔다. 전체 빌드는 JDK 17에서 하며 코어·CLI는 Java 8 실행도 검증한다.

### 결정 필요 ② review-api 프레임워크

| 선택지 | 장점 | 운영 부담 |
|---|---|---|
| Spring Boot 3 | Java 17에서 요청 검증, 보안 필터, DB 연동, 상태·지표 수집을 구성하기 편하다. | 의존성과 메모리가 늘어난다. [3.5 공개 지원 종료 공지](https://spring.io/blog/2026/06/25/spring-boot-3-5-16-available-now/)에 따라 3.x를 고정하려면 패치 지원 계약을 확인해야 한다. |
| [JDK HttpServer](https://docs.oracle.com/en/java/javase/17/docs/api/jdk.httpserver/com/sun/net/httpserver/HttpServer.html) | 기존 구현을 이해하기 쉽고 경량 로컬 서버에 적합하다. | 인증, 요청 검증, 오류 표준화, DB 작업과 관측 기능의 연동을 팀이 직접 유지해야 한다. |

**추천**은 기존 서버에 HttpServer를 유지하고 새 서비스에는 패치 지원을 받는 Spring Boot를 적용하는 것이다. 두 후보 중 3.x는 상용 지원이 있는 경우에 권한다. 공개 지원만 쓴다면 [Java 17과 호환되는 4.1 계열](https://docs.spring.io/spring-boot/4.1/system-requirements.html)을 추가 후보로 두고 착수 시점에 지원 상태와 사내 표준을 확인한다.

## 4. 규칙 분석과 PR 표시 계약

### 변경 범위

1. `DiffParser`는 unified diff의 새 경로와 각 hunk의 새 줄 번호로 추가·수정된 줄 구간을 만든다. 문맥 줄은 번호만 전진시키고 삭제 줄은 새 번호를 소비하지 않는다. 이름 변경은 새 경로에 연결하고 삭제 전용 파일과 바이너리는 건너뛴 이유를 남긴다.
2. head의 **파일 전체**에 기존 규칙을 적용한다. `scope=changed`이면 발견 범위 `[line, endLine]`이 변경 구간과 겹치는 것만 남긴다. 요약과 `failOn`도 이 결과로 계산한다. `full`은 변경 필터를 생략한다.
3. 예를 들어 40~43행의 호출 중 42행만 바뀌었다면 결과에는 40~43행을 유지하고 코멘트는 42행에 단다. 20행의 기존 문제는 제외한다. 변경한 대입이 다른 줄의 미변경 호출에 영향을 주는 사례는 이 방식으로 누락될 수 있어 정기 전체 검사로 보완한다.
4. **결정 필요 ③** 변경 모드에서 patch가 없거나 잘렸을 때 요청 전체를 거절하거나 해당 파일을 불완전으로 표시할 수 있다. 봇이 먼저 diff를 다시 구하고, 실패하면 해당 파일을 `incomplete`로 표시하는 안을 권한다. 경로 불일치나 잘못된 hunk는 입력 오류로 반환한다. 전체 파일 코멘트로 자동 전환하지 않는다.

### 위치, 식별자, 설정

- 기존 생성자와 접근자, JSON `rule` 키를 유지한다. `endLine`, `endColumn`, `fingerprint`를 JSON에 추가하고 새 API에서는 `ruleId`를 사용한다. 노드의 끝 위치를 전달하고 시작점만 아는 규칙은 해당 토큰 또는 한 문자 범위로 제한한다.
- fingerprint는 규칙 ID, 저장소 상대 경로, 앞뒤 공백을 없애고 연속 공백을 하나로 줄인 시작 줄을 구분해 SHA-256으로 계산한다. 경로 구분자는 `/`로 통일하고 줄 번호는 제외한다. 같은 파일에서 동일한 문장이 반복될 수 있으므로 DB의 유일 키로 쓰지 않는다. PR별로 이전 코멘트와 현재 발견을 주변 문맥과 위치로 일대일 대응시킨다.
- `CodeAnalyzer.rules()`와 CLI `rules [--format json]`는 29개 규칙의 ID, 이름, 분류, 기본 심각도, CWE, 설명, 수정 가이드, 잘못된 예와 개선 예를 공유한다. 설정이 없을 때는 기존의 문맥별 심각도를 보존한다.
- **결정 필요 ④** 설정 형식은 `.codeanalyzer.yml`과 `.codeanalyzer.json` 중 선택한다. 코어에 이미 있는 JSON 파서를 재사용할 수 있어 JSON을 권한다. 2단계에서 파일명을 확정해 CLI·Action·App 모두 같은 파일을 읽는다. 규칙 활성화, 심각도 재정의, 제외 경로 glob, 실패 기준을 지원한다. PR 검사는 신뢰한 base 설정을 사용하고 저장소나 요청 설정이 조직의 필수 정책을 완화하지 못하게 한다.

### SARIF 2.1.0

`SarifWriter`는 `tool.driver.rules`에 규칙 설명과 수정 방법을, `results`에 `ruleId`, `level`, 메시지, 저장소 상대 URI, `region`, `partialFingerprints`를 기록한다. 내부 좌표는 1부터 세고 끝 문자를 포함한다. [SARIF 규격 §3.30](https://docs.oasis-open.org/sarif/sarif/v2.1.0/os/sarif-v2.1.0-os.html)에 맞춰 출력 시 끝 열만 다음 문자 위치로 바꾼다. 예를 들어 4~6열은 `startColumn=4, endColumn=7`이다.

| 내부 심각도 | SARIF level |
|---|---|
| INFO, LOW | `note` |
| MEDIUM | `warning` |
| HIGH, CRITICAL | `error` |

원래 심각도는 별도 속성에 보존하고 실패 기준도 원래 5단계로 계산한다. [GitHub 지원 범위](https://docs.github.com/en/code-security/reference/code-scanning/sarif-files/sarif-support)에 맞춰 규칙 참조와 경로를 검사한다. 스키마 검증과 실제 업로드 검증을 분리한다. 기본 SARIF에는 규칙 결과만 담고 AI 제안은 PR에 따로 표시한다.

## 5. 서비스와 AI 리뷰

### 리뷰 요청과 결과

| 경로 | 제안하는 동작 |
|---|---|
| `GET /v1/example` | 인증 없이 서버의 고정 예제와 분석 결과만 반환한다. 입력을 받지 않고 DB에 기록하지 않는다. |
| `GET /v1/reviews` | 인증한 키의 보존 기간 내 최근 50건을 최신순으로 반환한다. 원문과 개별 지적 내용은 목록에서 제외한다. |
| `POST /v1/reviews` | 선택적 `repository, base, head`, 파일별 `path, content, patch`, 옵션 `scope, llm, failOn, config`를 받는다. 작은 작업은 200과 결과, 큰 작업은 202와 `id, status=queued`를 준다. |
| `GET /v1/reviews/{id}` | 요청 주체의 조회 권한을 확인한다. 작업 상태, 파일별 검사 여부·오류·생략 사유, 출처별 심각도 집계, 통과 여부, 발견 목록을 반환한다. |
| `GET /v1/reviews/{id}/sarif` | 같은 권한과 보존 기한을 적용해 완료된 규칙 분석의 SARIF를 반환한다. |
| `GET /v1/rules`, `GET /v1/health` | 코어 규칙 카탈로그와 최소한의 서비스 상태를 각각 제공한다. |

발견 항목은 `source=rule|llm`, 규칙 또는 제안 유형 ID, 분류, 심각도, 해당 시 CWE, 경로와 시작·끝 좌표, 메시지, 수정 가이드, fingerprint를 갖는다. `confidence`는 LLM 전용이다. 줄만 아는 AI 제안은 열 정보가 없음을 명시한다. 심각도 기준 충족 여부와 검사 완료 여부는 분리한다. 미지원 파일은 `rulesApplied=false`로 표시하고, 어휘·구문 오류로 일부를 놓친 경우도 요약에 노출한다. 검사된 파일이 0개라면 통과로 표시하지 않는다.

### 작업과 데이터 수명

- API 키는 해시로 보관하고 키별 요청 수·사용량·동시 작업 수를 제한한다. 다른 설치나 키의 결과는 조회할 수 없다. CORS는 기본 비활성으로 두고 필요한 출처만 허용한다. 인증 실패, 권한 부족, 크기 초과, 요청 한도 초과는 각각 401, 403, 413, 429로 구분한다.
- **결정 필요 ⑤** 즉시 처리 경계는 파일 수·바이트 기준 또는 예상 소요 시간 기준으로 정할 수 있다. 초기에는 측정하기 쉬운 파일 수와 바이트를 권한다. 파일당·전체 크기, 파일 수, 분석 시간, 동시 실행의 절대 상한은 큐에도 적용한다. 상한을 넘는 요청은 명시적으로 거절하고 봇은 제출 전에 분할하거나 생략 목록을 만든다.
- PostgreSQL에 작업·결과·요약을 저장한다. 초기에는 상태와 큐 등록을 한 트랜잭션으로 처리할 수 있는 DB 큐를 쓴다. `queued → running → completed | failed | timed_out` 전이를 기록하고 작업 점유 기한과 재시도 횟수를 제한한다. 일시 장애만 재시도한다. 완료 알림은 사전 등록된 목적지로만 보내며 작업 ID·상태·시각에 HMAC 서명을 붙인다.
- **결정 필요 ⑥** 원본은 즉시 폐기하거나 비동기 처리 동안만 암호화해 임시 보관한다. 동기는 메모리 처리, 비동기는 짧은 만료 기한과 완료·실패 시 삭제를 권한다. 저장 금지 저장소는 메모리 처리 또는 승인된 커밋 재조회만 허용한다. 재조회할 수 없는 작업은 유실 시 재제출이 필요하다. 결과·캐시의 보존 일수는 설치별로 정하고 로그에는 원문, patch, 프롬프트, 비밀값을 남기지 않는다.

### 선택적 LLM 단계

1. `LlmReviewer`에 클라우드와 사내 로컬 구현을 둔다. **결정 필요 ⑦** 정책은 `off`, `local`, `cloud` 중 키·설치별로 허용 모드를 정한다. 기본은 `off`, 민감 저장소는 외부 전송 금지를 권한다. 로컬 장애 시 클라우드로 우회하지 않는다.
2. 변경 hunk와 제한된 문맥, 경로·언어, 관련 규칙 결과만 보낸다. `hardcoded-secret` 탐지와 별도 키 패턴으로 주석·삭제 줄·메시지까지 마스킹하고 처리 여부를 기록한다. 마스킹에 실패하면 전송하지 않는다.
3. 코드와 주석은 신뢰할 수 없는 데이터다. 버전 관리하는 지시문과 입력을 분리하고 도구 호출 권한을 주지 않는다. JSON 스키마로 유형, 심각도, 메시지, 제안, 신뢰도 범위를 검사한다. 형식 오류는 한 번만 재시도한다. 경로와 줄 범위가 실제 변경에 속하지 않거나 신뢰도 기준 미만이면 버린다. [OWASP의 프롬프트 인젝션 방어 지침](https://cheatsheetseries.owasp.org/cheatsheets/LLM_Prompt_Injection_Prevention_Cheat_Sheet.html)을 따른다.
4. 동일 위치·동일 의미라면 규칙을 대표 결과로 유지하고 AI 보충 설명은 출처가 표시된 별도 필드로 둔다. 서로 다른 문제는 각각 표시한다. AI 실패 시 규칙 결과와 실패 사유를 반환한다. AI 제안은 기본적으로 병합을 차단하지 않는다.
5. 보안 지적이 있거나 인증·SQL·파일 처리를 바꾸는 hunk부터 토큰 한도 안에서 처리한다. 키별 월 예산과 요청별 비용을 기록한다. 캐시는 설치·저장소별로 격리하고 마스킹된 입력, 모델, 프롬프트·정책 버전이 일치할 때만 재사용한다. 생략된 hunk 수를 알린다.

## 6. GitHub 게시와 위험 관리

- **Action**은 `pull_request`에서 신뢰한 버전의 분석기만 실행한다. PR 코드를 빌드하거나 실행하지 않는다. `local`은 Docker CLI로만 분석하고 `api`는 키를 사용해 리뷰 API를 호출한다. 기본 권한은 `contents: read`이며 댓글 게시와 SARIF 업로드 작업에만 각각 `pull-requests: write`, `security-events: write`를 요청한다.
- [fork PR의 기본 권한](https://docs.github.com/en/actions/reference/workflows-and-actions/events-that-trigger-workflows#workflows-in-forked-repositories)에서는 키가 전달되지 않고 토큰도 읽기 전용이다. 자동으로 local을 선택하고 허용되지 않은 게시 작업은 생략해 워크플로 요약과 결과 파일을 남긴다. 비밀값과 쓰기 권한이 있는 환경에 신뢰할 수 없는 PR 내용을 들이지 않도록 `pull_request_target`은 쓰지 않는다.
- **App**은 [수신 본문의 서명](https://docs.github.com/en/webhooks/using-webhooks/validating-webhook-deliveries)을 검증한 뒤 설치 이벤트와 PR의 opened, synchronize, reopened를 처리한다. 설치 토큰으로 대상 저장소의 파일·diff만 읽고 PR 코멘트와 Check Run에 필요한 권한만 부여한다. 설치·저장소·PR·base·head가 같은 이벤트는 한 번만 처리한다.
- 게시 전 최신 head와 분석한 SHA를 대조한다. PR 요약은 봇이 작성한 한 건을 갱신한다. 줄 코멘트는 fingerprint로 재게시를 막고 `[규칙 sql-injection · CWE-89]`와 `[AI 리뷰 · 신뢰도 0.8]`처럼 구분한다. 게시할 수 없는 위치는 요약에 남긴다.

| 위험 | 대응과 확인 방법 |
|---|---|
| 오탐·누락 | 사람이 확인한 정답과 규칙별 정밀도·재현율을 비교한다. 억제 주석 추가와 파싱 실패가 검토 범위를 줄였는지도 표시한다. |
| LLM 환각·인젝션 | 범위 밖 지적과 잘못된 응답을 제거한다. 지시문이 든 주석, Markdown 링크·멘션이 포함된 응답으로 게시 전 검증과 이스케이프를 시험한다. |
| 코드·비밀값 유출 | 외부 전송을 기본 차단한다. 가짜 키가 요청·로그·결과·SARIF에 남지 않는지와 다른 설치의 결과에 접근할 수 없는지 검사한다. |
| 비용 초과·대용량 PR | 예산, 시간, 파일 수, CPU·메모리 상한을 둔다. 생략 파일과 중단 사유를 요약하고 다른 작업이 계속 처리되는지 시험한다. |
| 미지원 언어 | TSX만 바꾼 PR에서 검사한 파일 0개와 미지원 사유가 보여야 한다. 빈 발견 목록을 안전 판정으로 해석하지 않는다. |

**결정 필요 ⑧** 사내 적용은 권고만 게시하거나 검증된 규칙으로 체크를 실패시킬 수 있다. 처음에는 권고만 운영하고 오탐을 검토한 뒤 규칙별로 차단을 활성화하는 안을 권한다. 명시적으로 설정한 `failOn`은 CLI·API·체크에서 동일하게 적용한다. LLM 차단은 별도 승인 옵션으로 둔다.

## 7. 단계별 로드맵과 완료 기준

각 단계의 테스트 결과와 미해결 결정을 기록한 뒤 다음 단계로 진행한다. 모든 단계에서 기존 `mvn test` 통과와 신규 동작의 자동 테스트를 요구한다. 아래 항목은 향후 검증할 기준이다.

| 단계 | 산출물 | 완료 기준 |
|---|---|---|
| 2. 코어 확장 | Finding 확장, 규칙 카탈로그, 설정, `DiffParser`, `--diff`, `SarifWriter`, `--format sarif` | Java 8 호환·런타임 의존성 0개 유지. 줄 삽입 후 fingerprint 불변, 반복 문장 구분, 변경 밖 지적 제외, 여러 줄 교차·경로 변경·삭제·설정 우선순위 검증. 29개 규칙과 양쪽 예시 확인. SARIF 스키마 검증은 테스트 전용 의존성으로 수행하고 GitHub 호환 필드를 검사한다. README의 CLI·라이브러리 사용법을 갱신한다. |
| 3. 리뷰 API | 독립 서비스, PostgreSQL, 작업 큐, OpenAPI, Compose, README의 curl 예시 | 여러 파일과 patch를 제출해 변경 결과만 얻는다. 200·202 처리와 조회·서명 알림, 인증·권한 실패, 요청 한도, 크기 초과, 미지원 언어, 시간 초과와 원본 삭제를 통합 테스트한다. 기존 서버의 응답 호환성도 확인한다. |
| 4. AI 리뷰 | 클라우드·로컬 어댑터, 버전별 프롬프트, 마스킹·검증·비용 기록 | 고정 응답을 주는 가짜 리뷰어로 병합, 스키마 실패·재시도, 변경 밖 응답, 낮은 신뢰도, 인젝션, 비밀값 제거, 예산 초과를 검증한다. AI 장애에도 규칙 결과와 기본 통과 판단이 유지된다. |
| 5. GitHub Action | `action.yml`, 실행 스크립트, 자체 적용 워크플로, 입력·권한·fork·억제 사용법 | 테스트 PR에서 SQL 조립과 가짜 하드코딩 키의 변경 줄에만 코멘트가 달리고 SARIF가 업로드된다. 재푸시 후 중복 없이 요약 한 건이 갱신된다. 설정한 기준 이상이면 체크가 실패하고 fork는 키 없이 분석된다. |
| 6. GitHub App | 설치별 설정·보존·LLM 정책, Check Run과 annotation, 권한·개인정보 처리 문서 | 잘못된 서명과 중복 이벤트를 테스트한다. 테스트 저장소에 설치해 Check Run과 댓글 생성, 대용량 PR의 생략 목록, 설치 간 격리를 확인한다. |
| 7. 정확도 평가 | 규칙·모델·프롬프트 버전별 기준선, CI, 자동 생성 `docs/evaluation.md` | 라이선스를 확인한 OWASP Benchmark·Juliet 관련 CWE와 Python 라벨 표본은 Git에서 제외한다. 규칙별 정밀도·재현율과 정답이 있는 PR의 LLM 검출률·오탐률·비용·지연을 표로 비교한다. JDK·CPython의 지적 건수는 별도로 추적하며 수동 확인 전에는 오탐으로 세지 않는다. 규칙을 의도적으로 손상한 시험에서 CI가 실패한다. |
| 8. 배포·운영 | 운영 Compose 예시, 환경 변수 표, 장애 대응 절차, 의존성 검사 CI | 비루트·읽기 전용 실행, 자원 제한과 깊은 중첩 입력, 시크릿 주입, 로그 비노출, 보존 만료·삭제를 검증한다. 요청 수·지연·실패율·토큰·비용 지표로 장애 원인을 추적하고 복구 절차를 재현한다. |

**2단계 착수 전**에는 변경 정보 누락 처리(③)와 설정 형식(④)을 먼저 정한다. 모듈 전환과 프레임워크, 요청 상한과 원본 보존(①·②·⑤·⑥)은 3단계, 외부 전송(⑦)은 4단계, 병합 정책(⑧)은 5단계 착수 전에 확정한다.
