# 코드 리뷰 서비스 로컬 사용·관리 안내서

Windows PowerShell과 Docker Desktop에서 웹 화면, 리뷰 API, PostgreSQL, 로컬 AI를 함께 쓰는 방법입니다. 명령은 저장소 루트 `D:\Compiler_in_Java`에서 실행합니다. 다른 위치에 설치했다면 첫 경로만 바꾸세요.

| 지금 할 일 | 바로가기 |
|---|---|
| 처음 실행하거나 PC를 다시 켰다 | [시작과 종료](#시작과-종료) |
| 운영 서버 배포와 장애 대응을 준비한다 | [운영 배포 전 검증](#운영-배포-전-검증) · [운영 안내서](docs/operations.md) |
| 파일을 검사하고 문제 위치를 보고 싶다 | [웹 화면과 Git 변경분](#웹-화면과-git-변경분) · [결과 해석](#결과-해석) |
| 규칙이나 AI가 문제를 얼마나 잘 찾는지 확인하고 싶다 | [정확도와 회귀 테스트](#정확도와-회귀-테스트) · [평가 결과](docs/evaluation.md) |
| DB가 어디에 연결됐는지 궁금하다 | [연결 구조](#연결-구조) · [DB 조회와 보관](#db-조회와-보관) |
| 다른 프로그램에서 호출하고 싶다 | [API 연동](#api-연동) |
| 요청 수, 실패율, AI 사용량을 확인하고 싶다 | [운영 지표 조회](#운영-지표-조회) |
| GitHub PR에서 자동으로 검토하고 싶다 | [Action과 App 선택](#github-pr-자동-리뷰) |
| PC를 옮기거나 Docker를 정리하려 한다 | [백업과 이전](#백업과-이전) |
| 접속이나 분석이 안 된다 | [문제 해결](#문제-해결) |
| 소스나 설정을 수정하려 한다 | [개발과 설정](#개발과-설정) |

**가장 중요한 세 가지**

- 웹과 API는 [http://127.0.0.1:8081/](http://127.0.0.1:8081/)에서 함께 제공합니다. 현재 PC에서만 접속할 수 있습니다.
- 리뷰 기록은 Docker의 PostgreSQL 볼륨에 있고, 접속에 필요한 키와 암호는 Windows 사용자 폴더의 `local.env`에 있습니다. Git 저장소만 복사하면 두 가지 모두 빠집니다.
- 이 도구는 코드의 문제와 수정 방향을 찾아 사람이 판단하도록 돕습니다. **로컬 AI**는 코드를 검토하는 기능입니다. 작성자가 AI인지 판정하거나 제출한 코드로 모델을 자동 학습하는 기능은 없습니다.

## 시작과 종료

Docker Desktop을 Linux 컨테이너 모드로 실행합니다. 최초 실행은 이미지, 빌드 의존성, 모델을 받기 위해 인터넷과 디스크 여유 공간이 필요합니다. 기본 Docker 실행에는 Windows용 Java, Maven, PostgreSQL, Ollama 또는 별도 웹 서버가 필요하지 않습니다.

### 처음 실행할 때

```powershell
Set-Location 'D:\Compiler_in_Java'
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\tools\review-local.ps1 Start
```

`Start`는 최초 설정을 생성하고, 이미지를 빌드한 뒤 리뷰 API, PostgreSQL, Ollama를 올립니다. 로컬 기본 모델 `qwen2.5-coder:1.5b`가 없으면 다운로드하고 API와 DB 연결을 확인합니다. 마지막에 웹 주소가 출력되면 [코드 리뷰 화면](http://127.0.0.1:8081/)을 여세요. 로그인 없이 고정된 Python 예제를 볼 수 있습니다. 예제 조회는 리뷰 기록을 만들지 않습니다.

### 실행 구성 선택

| 목적 | 실행 방법 | 포함되는 서비스 |
|---|---|---|
| 웹에서 규칙과 AI로 검토 | 위의 `Start` | 리뷰 API와 웹 화면, PostgreSQL, Ollama |
| 모델 다운로드 없이 규칙만 검토 | [기본 Compose 실행법](README.md#기본-docker-compose로-규칙-검사만-시작) | 리뷰 API와 웹 화면, PostgreSQL |
| 토큰과 코드 지표 조회 | [코어 API와 CLI](README.md#명령줄과-docker) | 기존 `8080` 분석기 |
| 운영 설정을 잠깐 시험 | [운영 배포 전 검증](#운영-배포-전-검증) | 임의 포트의 임시 API와 별도 PostgreSQL |

로컬 AI 구성과 기본 리뷰 구성은 둘 다 기본 포트가 `8081`입니다. 한 가지만 실행하세요. 로컬 서비스를 이미 시작했다면 웹에서 **로컬 AI**를 끄는 것만으로 규칙 검사를 할 수 있습니다.

### 평소에 쓰는 명령

아래 명령은 **필요한 것만 하나씩** 실행하세요. 이미 정상 작동 중이라면 웹 화면을 바로 열면 됩니다.

```powershell
# 컨테이너 상태 확인
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\tools\review-local.ps1 Status

# API와 DB 연결 확인. 정상 응답의 status 값은 ok
Invoke-RestMethod 'http://127.0.0.1:8081/v1/health'

# 웹에 붙여넣을 로컬 API 키 복사
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\tools\review-local.ps1 CopyKey

# 로컬 AI까지 예제 한 건으로 점검. 실제 리뷰 기록과 사용량이 생김
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\tools\review-local.ps1 Test

# 작업을 마칠 때 서비스 종료
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\tools\review-local.ps1 Stop
```

- PC 재시작 후 서버가 꺼져 있거나 소스·웹 화면·설정을 바꿨으면 `Start`를 다시 실행합니다. 브라우저가 이전 화면을 보이면 Ctrl+F5로 새로고침합니다.
- `Stop`은 컨테이너와 기본 네트워크를 내립니다. DB와 모델 볼륨은 유지됩니다. 실행 중인 리뷰가 끝났는지 먼저 확인하세요. [Docker Compose 종료 동작](https://docs.docker.com/reference/cli/docker/compose/down/)
- `health`가 정상이더라도 모델 호출이 성공한다는 뜻은 아닙니다. AI까지 점검할 때는 `Test` 결과에서 `status`와 `llm.status`가 모두 `completed`인지 확인하세요.

## 웹 화면과 Git 변경분

### 파일 하나를 바로 검토할 때

1. **CopyKey** 명령을 실행하고 웹 오른쪽 위 **API 키**를 누릅니다. 붙여넣고 **연결하기**를 누른 뒤 클립보드에서 키를 지우세요. 화면은 키를 메모리에서만 사용하므로 새로고침하면 다시 연결합니다.
2. **파일 열기**로 UTF-8 Java 또는 Python 파일 하나를 선택합니다. 붙여넣을 때는 **+**로 예제를 비우고 오른쪽에서 언어를 선택합니다. 파일 확장자는 `.java`, `.py`, `.pyw`를 지원합니다.
3. **리뷰 실행**을 누릅니다. 기본은 전체 파일 규칙 검사입니다. **로컬 AI**를 켜면 파일 전체를 새로 추가한 변경분으로 간주합니다. 모델 입력 한도에 따라 일부 구간이 제외될 수 있습니다.
4. 심각도나 **보안**, **품질**, **AI 의견**을 선택합니다. 지적 항목을 누르면 편집기의 해당 줄이 강조됩니다. **검사 규칙**에서 규칙 이름, ID 또는 CWE 번호를 검색할 수 있습니다.
5. **내보내기**에서 전체 결과는 JSON, 규칙 결과는 SARIF로 받습니다. 최초 예제는 JSON만 제공합니다. 편집기에서 수정한 내용은 원래 파일에 자동 저장되지 않습니다. 수정 사항을 프로젝트에 반영하고 다시 검사하세요.
6. **리뷰 기록**에서 같은 키로 제출한 최근 50건을 조회합니다. 기록에는 파일명·줄 번호와 결과가 표시됩니다. 원본 소스는 복원되지 않으므로 Git에서 버전을 관리하세요.

### 커밋 전에 바뀐 줄만 검토할 때

Git이 추적하고 있고 `HEAD`와 차이가 있는 파일을 지정합니다. 아래 경로는 실제 수정한 파일 경로로 바꾸세요. 다른 저장소의 절대 경로도 사용할 수 있습니다.

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\tools\review-local.ps1 Review -Path '.\app.py'
```

`Review`는 스테이징한 변경을 포함해 현재 파일을 `HEAD`와 비교합니다. 로컬 API에는 파일 전체와 차이 정보가 전달됩니다. 규칙 결과는 변경 줄로 좁히고, 로컬 모델은 추가·수정된 줄과 주변 문맥을 검토합니다. 삭제만 있는 변경은 모델이 검토할 새 줄이 없습니다. 스크립트는 커밋하거나 푸시하지 않습니다.

## 결과 해석

**처리가 끝났는지 → 빠진 파일이 있는지 → 규칙 기준을 통과했는지 → AI가 실제로 검토했는지** 순서로 확인합니다.

| 확인할 값 | 해석과 조치 |
|---|---|
| `status` | `queued`는 대기, `running`은 분석 중입니다. `completed`는 작업 종료를 뜻합니다. `failed`와 `timed_out`은 `error`를 확인합니다. |
| `summary.complete` | `false`이면 `files[]`의 `rulesApplied`, `errors`, `reason`을 확인합니다. 구문 오류나 지원하지 않는 언어로 검사 범위가 줄어들 수 있습니다. |
| `summary.passed` | 기본 `failOn=high`에서는 규칙 지적 중 HIGH 또는 CRITICAL이 있으면 실패합니다. `true`여도 검사 누락, 보통·낮음 지적, AI 의견이 남을 수 있습니다. |
| `findings[]` | `path`, `line`, `message`, `remediation`으로 위치·원인·수정 방법을 확인합니다. `source=rule`은 규칙, `source=llm`은 모델 의견입니다. |
| `llm.status` | AI를 요청한 경우 `completed`, `partial`, `skipped`를 확인합니다. 일부 검사나 생략은 `llm.reason`, `skippedHunks`를 함께 봅니다. |
| `summary.severityCounts` / `summary.llmSeverityCounts` | 각각 규칙과 AI 지적 건수입니다. 기본 설정에서 AI는 통과 여부에 영향을 주지 않습니다. 모델의 `confidence`는 실제 정답률이 아닙니다. |

예를 들어 `completed`, `passed=true`, `complete=false`가 함께 나오면 **검사를 마치지 못한 파일부터 다시 확인**합니다. 검토 후에는 단위 테스트와 실제 실행 결과를 함께 확인하세요. 규칙 검사와 모델 검토만으로 안전을 보장할 수 없습니다.

## GitHub PR 자동 리뷰

| 선택 | 준비할 것 | 결과를 확인하는 곳 |
|---|---|---|
| [GitHub Action](docs/pr-review-action.md) | 저장소에 [워크플로](.github/workflows/code-review.yml)와 [Action](action.yml) 적용. 기본 모드는 GitHub 러너에서 실행하며 내 PC를 켜 둘 필요가 없습니다. | Actions 실행 요약, 같은 저장소 PR의 댓글 및 설정에 따른 SARIF 업로드 |
| [GitHub App](docs/github-app.md) | App 등록·설치, 웹훅 수신용 HTTPS 주소, App ID·서명 비밀값·개인 키, 실행 중인 리뷰 서비스 | GitHub Check Run의 요약·파일 주석 및 PR 줄 댓글 |

Action에서 API 모드를 선택하면 러너가 접근할 수 있는 리뷰 서버와 키가 필요합니다. 포크와 Dependabot PR은 로컬 규칙 검사로 제한됩니다. 한 저장소에 Action과 App을 동시에 적용하면 리뷰가 중복될 수 있습니다.

App을 로컬에서 시험할 때는 [등록 및 키 설정](docs/github-app.md)을 먼저 마치고 `%LOCALAPPDATA%\CodeAnalyzerReview\github.env`를 준비하세요. 외부에서는 `POST /github/webhook`만 전달합니다. [코드·개인정보 처리 방침](docs/github-app-privacy.md)도 확인하세요.

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\tools\review-local.ps1 Start -GitHubApp
```

App을 계속 사용하려면 재빌드할 때도 `-GitHubApp`을 붙입니다. 일반 `Start`는 App을 끕니다. GitHub 연동은 기본 로컬 설치에 포함되지 않습니다.

## 연결 구조

```text
Windows의 브라우저 / PowerShell / 같은 PC의 프로그램
  └─ http://127.0.0.1:8081
       └─ review-api  (웹 화면 + Spring Boot API + 분석 작업 관리)
            ├─ db:5432        → PostgreSQL 16 / reviews
            └─ ollama:11434   → qwen2.5-coder:1.5b  (AI 요청 시)
```

| 구분 | 로컬 기본 설정 |
|---|---|
| Compose 프로젝트 | `code-review-local` |
| 설정 조합 | [compose.review.yml](compose.review.yml) 위에 [compose.local.yml](compose.local.yml)을 적용 |
| 웹·리뷰 API | `code-review-local-review-api-1` · Windows `127.0.0.1:8081` → 컨테이너 `8081` |
| DB | `code-review-local-db-1` · 이미지 `postgres:16-alpine` · DB `reviews` · 사용자 `review` |
| API에서 쓰는 JDBC 주소 | `jdbc:postgresql://db:5432/reviews` |
| 로컬 모델 | `code-review-local-ollama-1` · `http://ollama:11434/v1/chat/completions` |
| 외부 연동 | 로컬 설정에서 Ollama 클라우드 기능, 클라우드 모델 호출, Webhook 비활성화 |

**DB는 이 PC의 Docker 안에서 실행됩니다.** `db`와 `ollama`는 Compose 내부에서 사용하는 서비스 이름입니다. Windows에 별도로 설치한 PostgreSQL과 독립적입니다. Windows의 `localhost:5432`로 접속하면 이 DB에 연결되지 않습니다. `Status`의 `5432/tcp`, `11434/tcp`는 내부 포트입니다. 호스트에 연결된 포트에는 `127.0.0.1:8081->8081/tcp`처럼 화살표가 표시됩니다.

[application.properties](review-api/src/main/resources/application.properties)의 `127.0.0.1:5432`는 환경 변수 없이 JAR를 직접 실행할 때의 기본값입니다. Docker 실행 시 Compose가 `REVIEW_DB_URL`을 `db:5432` 주소로 지정합니다.

루트의 [docker-compose.yml](docker-compose.yml)은 기존 분석기 API와 CLI용입니다. 기존 `8080` 서버는 토큰·지표·유사도 등의 기능을 제공합니다. 리뷰 화면과 기록을 쓸 때는 `review-local.ps1 Start`로 `8081` 서비스를 실행하세요. JavaScript·JSX·TypeScript·TSX·XML·Decaf의 토큰·지표 지원과 Java·Python 전용 구문·보안·품질 검사는 범위가 다릅니다.

## DB 조회와 보관

### 포트를 열지 않고 확인하기

`Start`로 서비스를 올린 뒤 아래 명령을 사용합니다. 각 명령은 DB 컨테이너 내부의 `psql`을 사용합니다. Windows에 따로 설치할 필요가 없습니다.

```powershell
# 접속 대상 확인. reviews / review가 나오는지 확인
docker exec code-review-local-db-1 psql -X -U review -d reviews -c "SELECT current_database(), current_user;"

# 테이블 목록
docker exec code-review-local-db-1 psql -X -U review -d reviews -c "\dt"

# 상태별 건수
docker exec code-review-local-db-1 psql -X -U review -d reviews -c "SELECT status, count(*) FROM review_jobs GROUP BY status;"

# 최근 작업의 시각과 오류 코드만 확인
docker exec code-review-local-db-1 psql -X -U review -d reviews -c "SELECT created_at, status, finished_at, error_code FROM review_jobs ORDER BY created_at DESC LIMIT 10;"
```

DB 직접 조회는 관리용입니다. 웹과 API는 요청한 키의 기록만 보여주지만 위 SQL은 **모든 키의 작업**을 집계합니다. 일반적인 결과 조회는 웹의 **리뷰 기록**이나 API를 사용하세요.

| 저장 대상 | 위치와 기본 보관 정책 |
|---|---|
| 작업과 결과 | `review_jobs`에 상태, 시각, 파일 경로, 지적 사항, SARIF 등이 들어갑니다. 종료 후 기본 168시간(7일)이 지나면 조회에서 제외하고 약 60초 간격으로 삭제합니다. GitHub 작업은 저장소별 보관 정책을 적용할 수 있습니다. |
| 비동기 입력 | `review_jobs.payload`에 암호화해 임시 저장합니다. 기본 만료 시간은 300초이며 만료 작업은 약 1초 간격으로 확인합니다. 동기 요청은 원문을 DB에 저장하지 않습니다. |
| 요청 횟수 | `review_usage`에 API 키 해시별 분당 요청 수를 저장합니다. 30일 기준으로 정리합니다. |
| AI 사용량 | `review_llm_usage`에 키 해시와 UTC 월별 토큰·비용을 집계합니다. 리뷰 결과의 7일 보관 정책과 별개입니다. |
| GitHub App | `github_installations`, `github_policies`, `github_reviews`에 설치 상태, 정책, PR 작업을 기록합니다. App을 비활성화해도 스키마는 준비됩니다. |
| PostgreSQL 파일 | Docker 볼륨 `code-review-local_reviews` → DB 컨테이너의 `/var/lib/postgresql/data` |
| 모델 파일 | Docker 외부 볼륨 `code-review-local_ollama` → Ollama 컨테이너의 `/root/.ollama` |

**비동기 원본을 지우는 시점**은 `REVIEW_DELETE_ON_CLAIM`으로 정합니다.

- 로컬 기본값 `false`에서는 AI 호출 직전 또는 작업 완료·실패·만료 시 암호문을 지웁니다. 원본이 유효하면 일부 워커 장애에 대해 최초 시도를 포함해 최대 3회 처리합니다.
- 운영 기본값 `true`에서는 대기 중에만 암호문을 저장합니다. 워커가 작업을 가져가는 즉시 DB에서 지우므로 이후 워커가 중단되면 자동 재시도할 수 없습니다. 실패 상태를 확인한 뒤 원본 파일로 새 요청을 제출하세요.

초기 테이블과 인덱스는 서비스 시작 시 [schema.sql](review-api/src/main/resources/schema.sql)로 준비합니다. 볼륨의 물리 파일을 직접 편집하지 마세요. 입력이 만료돼도 DB 백업이나 변경 기록(WAL)에 암호화된 데이터가 남을 수 있습니다. 파일명과 AI 응답에 민감한 내용이 포함될 수 있으므로 결과 파일도 보호하세요.

### 키와 비밀번호

최초 `Start`가 사용자 폴더에 `%LOCALAPPDATA%\CodeAnalyzerReview\local.env`를 만듭니다. PowerShell에서는 다음 명령으로 **존재 여부만** 확인할 수 있습니다.

```powershell
Test-Path -LiteralPath "$env:LOCALAPPDATA\CodeAnalyzerReview\local.env"
```

| 설정명 | 역할 |
|---|---|
| `LOCAL_CLIENT_KEY` | 웹과 외부 호출 프로그램에서 사용하는 원본 API 키입니다. `CopyKey`가 이 값만 복사합니다. |
| `REVIEW_KEY_HASHES` | 서버가 허용하는 API 키의 SHA-256 해시 목록입니다. 원본 키를 대신해 요청 헤더에 넣으면 인증되지 않습니다. |
| `REVIEW_DB_PASSWORD` | 리뷰 서비스의 PostgreSQL 접속 암호입니다. 브라우저 로그인에는 사용하지 않습니다. |
| `REVIEW_QUEUE_KEY` | 비동기 분석 입력의 암호화·복호화에 사용합니다. |
| `REVIEW_PORT` | 호스트의 웹·API 포트입니다. 기본값은 8081이며 로컬 스크립트의 호출 주소도 8081로 고정돼 있습니다. |

설정 파일은 평문입니다. Git, 메신저, 화면 캡처에 포함하지 마세요. 키를 공유하면 과거 리뷰와 사용량 한도도 공유합니다. 기존 볼륨을 유지한 채 파일을 삭제하면 다음 `Start`가 다른 키와 암호를 생성하며 기존 DB 접속과 기록 조회에 문제가 생길 수 있습니다.

## API 연동

[OpenAPI 명세 보기](http://127.0.0.1:8081/openapi.yaml) · [저장소의 명세 파일](review-api/src/main/resources/static/openapi.yaml)

아래 경로는 웹 서버 주소 `http://127.0.0.1:8081`을 기준으로 합니다. 인증이 필요한 `/v1` 요청은 헤더 `X-API-Key`에 해당 용도의 원본 키를 넣습니다.

| 메서드와 경로 | 인증 | 용도 |
|---|---|---|
| `GET /v1/health` | 없음 | API·DB 연결 확인 |
| `GET /v1/metrics` | 별도 지표 키 | 요청 수·실패율·처리 시간·월별 AI 사용량 조회. 로컬 기본값은 비활성화 |
| `GET /v1/example` | 없음 | 고정된 예제와 규칙 결과 확인 |
| `GET /v1/rules` | 필요 | 검사 규칙과 수정 지침 조회 |
| `POST /v1/reviews` | 필요 | 코드 검토 요청 |
| `GET /v1/reviews` | 필요 | 이 키로 만든 보관 기간 내 최근 50건 |
| `GET /v1/reviews/{id}` | 필요 | 작업 상태와 상세 결과 조회 |
| `GET /v1/reviews/{id}/sarif` | 필요 | 완료된 규칙 결과를 SARIF로 조회 |
| `POST /github/webhook` | GitHub 서명 | App을 켰을 때만 GitHub가 이벤트를 전송합니다. 일반 리뷰 요청에는 사용하지 않습니다. |

### PowerShell에서 실제로 호출하기

다음 블록은 예제 Python 코드를 규칙 검사에 제출하고 최대 약 60초 동안 결과를 기다립니다. 로컬 설정에서 키를 읽어 요청에만 사용합니다. 실행하면 리뷰 기록 한 건이 생깁니다.

```powershell
$base = 'http://127.0.0.1:8081/v1'
$settingsFile = "$env:LOCALAPPDATA\CodeAnalyzerReview\local.env"
$localConfig = Get-Content -LiteralPath $settingsFile -Raw | ConvertFrom-StringData
$reviewHeaders = @{ 'X-API-Key' = $localConfig.LOCAL_CLIENT_KEY }
try {
    $payload = @{
        files = @(@{ path = 'example.py'; content = "import requests`nrequests.get('https://example.com')`n" })
        options = @{ scope = 'full'; llm = 'off'; failOn = 'high' }
    } | ConvertTo-Json -Depth 5

    $job = Invoke-RestMethod "$base/reviews" -Method Post -Headers $reviewHeaders `
        -ContentType 'application/json' -Body ([Text.Encoding]::UTF8.GetBytes($payload)) -ErrorAction Stop
    for ($i = 0; $i -lt 30 -and $job.status -in @('queued','running'); $i++) {
        Start-Sleep -Seconds 2
        $job = Invoke-RestMethod "$base/reviews/$($job.id)" -Headers $reviewHeaders -ErrorAction Stop
    }
    $job | Select-Object id, status, error
    if ($job.status -eq 'completed') {
        $job.summary | Select-Object complete, passed, analyzedFiles, failOn
        $job.findings | Select-Object path, line, severity, source, ruleId, remediation
    }
} finally {
    Remove-Variable localConfig, reviewHeaders -ErrorAction SilentlyContinue
}
```

분석기는 제출한 예제 코드를 실행하지 않습니다. 위 예제에서는 일반적으로 `missing-timeout` 지적을 확인할 수 있습니다.

- **HTTP 200**이면 응답 본문에서 결과를 확인합니다. **HTTP 202**이면 응답의 `id`를 보관하고 제출할 때와 같은 키로 상세 결과를 조회합니다. 대기 시간이 끝나도 작업이 진행 중이면 기존 ID를 다시 조회하세요. 같은 파일을 다시 제출하면 새 작업이 생깁니다.
- `scope=full`은 전체 규칙 검사, `scope=changed`는 변경 줄 중심 검사입니다. 파일의 `content`에는 변경 후 전체 코드를 넣습니다. 변경 줄 검사나 `llm=local` 사용 시 각 파일에 추가·수정된 줄을 담은 unified diff 형식의 `patch`도 제공하세요. 웹과 `Review` 명령은 이 부분을 자동 처리합니다.
- 다른 PC에서 `127.0.0.1`을 쓰면 그 PC 자신을 가리킵니다. 여러 사용자가 접근하려면 별도 서버 배포, 접근 가능한 HTTPS 주소, 방화벽 정책, 호출자별 키와 보관 정책을 먼저 정하세요. 클라이언트는 리뷰 API만 호출하며 DB나 Ollama에 직접 연결할 필요가 없습니다.

## 운영 지표 조회

로컬에서는 기본적으로 지표 조회가 꺼져 있습니다. 단순히 서비스가 실행 중인지 확인할 때는 키 없이 `GET /v1/health`를 사용하세요. 사용량과 오류 추이를 보려면 **리뷰 키와 다른 지표 전용 키**가 필요합니다. `CopyKey`로 복사한 리뷰 키로는 지표를 조회할 수 없습니다.

1. 지표 전용 난수 키를 준비해 조회할 PowerShell 세션의 `MONITOR_KEY` 환경 변수에 주입합니다. 이 값은 클라이언트에서 사용합니다.
2. 키 원문을 UTF-8로 인코딩해 계산한 SHA-256 해시를 소문자 64자리 16진수로 준비합니다. `%LOCALAPPDATA%\CodeAnalyzerReview\local.env`에 `REVIEW_METRICS_KEY_HASH=계산한해시` 한 줄을 추가하거나 기존 값을 바꾸세요. 원본 지표 키는 이 파일에 넣지 않습니다.
3. `Start`로 설정을 다시 적용합니다. App을 쓰던 경우 `Start -GitHubApp`으로 실행하세요. 그런 다음 아래 명령으로 조회합니다.

```powershell
if (-not $env:MONITOR_KEY) { throw '지표 조회용 키를 먼저 설정하세요.' }
$metrics = Invoke-RestMethod 'http://127.0.0.1:8081/v1/metrics' -Headers @{ 'X-API-Key' = $env:MONITOR_KEY }
$metrics.httpSinceStart
$metrics.reviewsLastHour
$metrics.llmMonth
```

| 항목 | 확인할 내용 |
|---|---|
| `httpSinceStart` | API 재시작 이후 HTTP 요청 수, 4xx·5xx 건수, 5xx 비율과 평균 응답 시간(ms). 상태·지표 조회와 정적 파일은 제외합니다. |
| `reviewsLastHour` | 최근 1시간에 끝난 작업 수, 실패·시간 초과, 대기 포함 평균 처리 시간(ms). 규칙이 문제를 발견해 `passed=false`가 된 정상 완료는 실패 건수에서 제외합니다. |
| `llmMonth` | 모든 키의 UTC 월 누적 토큰과 `costMicrosUsd`입니다. 처리 중 예약도 포함됩니다. 1,000,000 단위가 1 USD이며 로컬 장비 비용은 집계하지 않습니다. |

`failureRate`는 0~1 사이의 비율입니다. 예를 들어 0.05는 5%입니다. HTTP 202로 접수된 뒤 분석이 실패할 수 있으므로 요청 실패율과 작업 실패율을 함께 봅니다.

## 백업과 이전

**일반 종료는 `Stop`으로 충분합니다.** Docker Desktop 초기화, 볼륨 삭제, PC 교체 전에는 다음 항목을 확인하세요. `docker compose down -v`는 이 구성의 DB 볼륨을 삭제할 수 있습니다.

1. 필요한 리뷰를 웹에서 JSON으로 내보냅니다. 규칙 결과만 별도로 쓰려면 SARIF도 받습니다. 소스 원본은 Git이나 별도 소스 백업으로 보관합니다.
2. 기존 계정과 키를 유지하려면 `local.env`를 접근 권한이 제한된 암호화 저장소에 보관하세요. DB 백업과 분리해 관리합니다.
3. DB 전체가 필요하면 진행 중인 리뷰가 끝난 뒤 아래와 같이 백업합니다. 스크립트는 DB 컨테이너 안에 고유한 이름의 파일을 만들고 목록을 확인한 뒤 Windows 사용자 폴더로 복사합니다.

```powershell
$stamp = Get-Date -Format 'yyyyMMdd-HHmmss'
$dump = "reviews-$stamp.dump"
$backupDir = Join-Path $env:LOCALAPPDATA 'CodeAnalyzerReview\backups'
New-Item -ItemType Directory -Force -Path $backupDir | Out-Null
$destination = Join-Path $backupDir $dump
docker exec code-review-local-db-1 pg_dump -U review -d reviews -Fc -f "/tmp/$dump"
if ($LASTEXITCODE -ne 0) { throw 'DB 백업 실패' }
docker exec code-review-local-db-1 pg_restore --list "/tmp/$dump"
if ($LASTEXITCODE -ne 0) { throw '백업 목록 확인 실패' }
docker cp "code-review-local-db-1:/tmp/$dump" "$destination"
if ($LASTEXITCODE -ne 0) { throw 'Windows로 복사 실패' }
Get-Item -LiteralPath $destination | Select-Object FullName, Length
```

4. 생성된 파일을 PC 밖의 보호된 백업 위치에 옮기세요. 위 경로는 로컬 작업용이며, 컨테이너의 임시 사본은 `Stop`으로 해당 컨테이너를 제거할 때 함께 사라집니다. 덤프에는 리뷰 데이터가 포함되며 파일 자체가 암호화되지는 않습니다.
5. 복구할 때는 기존 DB를 덮어쓰지 말고 분리된 PostgreSQL의 빈 DB에 먼저 복원해 테이블과 작업 건수를 확인하세요. 목록 확인만으로 실제 복원까지 검증되지는 않습니다. 모델은 `Start`로 다시 받을 수 있습니다. 보관 기한이 지난 작업은 복원 후에도 서비스의 정리 대상입니다.

자세한 명령은 [PostgreSQL 16 백업 안내](https://www.postgresql.org/docs/16/backup-dump.html)와 [pg_restore 설명서](https://www.postgresql.org/docs/16/app-pgrestore.html)를 참고하세요.

## 문제 해결

먼저 `Status`와 `/v1/health`를 확인하고 문제가 있는 서비스의 로그만 살펴보세요. 로그나 명령 출력은 외부에 공유하기 전에 키·파일 경로·입력 내용을 확인하세요.

```powershell
docker logs --tail 80 code-review-local-review-api-1
docker logs --tail 40 code-review-local-db-1
docker logs --tail 40 code-review-local-ollama-1
docker exec code-review-local-ollama-1 ollama list
```

| 증상 | 확인 순서 |
|---|---|
| 웹 페이지가 열리지 않음 | Docker Desktop이 실행 중인지, `Status`에 세 서비스가 나오는지, 주소가 `8081`인지 확인합니다. 서버가 내려가 있으면 `Start`를 실행합니다. |
| 8081 포트 사용 중 | `Get-NetTCPConnection -LocalPort 8081 -State Listen`으로 점유 프로세스 ID를 확인합니다. 이미 이 서비스가 떠 있다면 그대로 사용하세요. 포트 변경 시 Compose 설정과 스크립트의 주소를 함께 맞춰야 합니다. |
| `/v1/health`가 503 | DB 상태와 API 로그를 봅니다. 기존 볼륨과 최초 생성한 설정 파일의 조합인지 확인하세요. 문제 해결을 위해 볼륨이나 설정 파일부터 지우지 마세요. |
| 503 `SUBMISSION_BUSY` | 동시에 제출한 요청이 많습니다. 병렬 요청을 줄이고 잠시 뒤 재시도합니다. 202를 받은 요청은 기존 ID로 조회하세요. |
| 504 또는 `timed_out` | 규칙 분석 제한 시간을 초과했습니다. 파일을 나눠 검사하고 Docker의 CPU·메모리 사용량을 확인합니다. |
| `PAYLOAD_EXPIRED` 또는 `WORKER_LOST` | 대기열 만료나 워커 중단으로 처리가 끝났습니다. 서버를 복구한 뒤 원본 파일로 새 작업을 제출합니다. |
| 지표 조회만 404 또는 401 | 404이면 `REVIEW_METRICS_KEY_HASH` 설정과 재기동 여부를, 401이면 지표 전용 키를 확인합니다. |
| 401 또는 키 연결 실패 | `CopyKey`로 원본 키를 다시 붙여넣습니다. 새로고침 후에는 재연결해야 합니다. |
| 404 또는 과거 기록이 안 보임 | 제출한 키와 조회 키, 작업 ID, 종료 후 7일 경과 여부를 확인합니다. 목록은 50건까지이므로 ID가 있으면 상세 조회도 시도합니다. |
| 400 또는 413 | JSON 구조와 상대 경로, UTF-8 크기, patch를 확인하고 파일이나 요청을 나눕니다. |
| `SOURCE_TOO_DEEP` 또는 `REQUEST_TOO_COMPLEX` | 각각 소스의 중첩 깊이와 요청 JSON의 구조 제한입니다. 소스 구조를 단순화하거나 요청에 담은 파일·설정 항목을 줄이세요. |
| 429 | 같은 키의 분당 요청 한도를 확인하고 다음 분까지 기다립니다. 반복 조회도 횟수에 포함됩니다. |
| AI 의견이 0건 | AI를 켰는지, `llm.status`와 `llm.reason`이 무엇인지 봅니다. 검토 후 지적이 없을 수도 있고, 모델 호출이 생략됐을 수도 있습니다. |
| `NO_REVIEWABLE_CHANGES` | 지원 언어인지, 변경 후 파일과 patch의 경로가 맞는지, 추가·수정된 줄이 있는지 확인합니다. |
| `PROVIDER_UNAVAILABLE` 또는 `TIME_LIMIT` | Ollama 상태와 모델 목록을 확인합니다. 큰 파일은 변경분 중심으로 나눠 다시 검토합니다. |
| `TOKEN_LIMIT`, `CALL_LIMIT`, `BUDGET_LIMIT` | 각각 모델 입력 크기, 작업당 호출 수, 키별 월간 한도를 확인합니다. |
| `INVALID_RESPONSE` | 모델 응답이 검증을 통과하지 못했습니다. 규칙 결과를 먼저 보고 변경 범위를 줄여 다시 검토합니다. |

## 개발과 설정

### 어느 파일을 고치면 되는가

| 경로 | 담당 영역 |
|---|---|
| [src/main/java](src/main/java/) | 어휘·구문 분석, 보안·품질 규칙, CLI, 기존 HTTP 서버 |
| [review-api/src/main/java](review-api/src/main/java/) | API 키 검증, 요청 제한, 작업 처리, PostgreSQL 저장, 모델 연동 |
| [review-api/src/main/resources/static](review-api/src/main/resources/static/) | 웹 화면 HTML·CSS·JavaScript, 규칙 설명, 글꼴, OpenAPI 명세 |
| [tools/review-local.ps1](tools/review-local.ps1) | 로컬 실행, 설정 파일 생성, 키 복사, 테스트, Git 변경분 제출 |
| [tools/evaluation](tools/evaluation/README.md) / [docs/evaluation.md](docs/evaluation.md) | 규칙과 AI의 정확도 측정, 회귀 검사, 보고서 생성 |
| [tools/check-production.py](tools/check-production.py) / [compose.prod.yml](compose.prod.yml) | 운영 설정으로 별도 임시 환경을 만들어 검증 |
| [.github/workflows](.github/workflows/) / [.github/dependabot.yml](.github/dependabot.yml) | PR 자동 리뷰, 평가·운영 검사, 의존성 업데이트 |
| [review-api/Dockerfile](review-api/Dockerfile) | 코어 라이브러리를 빌드한 다음 Java 17 리뷰 서버 JAR를 패키징 |
| `target/`, `review-api/target/` | Maven이 빌드할 때 생성하는 클래스, JAR, 테스트 보고서. 직접 수정하지 않습니다. |
| `data/origin/` | 작성 출처 평가 실험용 로컬 데이터. 리뷰 DB·Ollama 모델과 별도로 관리하며 Git에서 제외합니다. |
| `data/evaluation/` | 공개 평가 ZIP의 로컬 캐시. 첫 전체 평가 때 내려받고 Git에서 제외합니다. |

### 로컬 기본 한도

| 항목 | 기본값 |
|---|---|
| 웹 제출 / API 제출 | 웹 한 번에 1개, API 요청당 최대 50개 |
| 입력 크기 | 파일당 UTF-8 1 MiB, JSON과 patch를 포함한 요청 전체 4 MiB |
| 구조 제한 | JSON 중첩 64단계, 문자열 밖 구조 문자(`[`, `{`, `,`, `:`) 16,384개, Java·Python 괄호와 들여쓰기 합계 128단계 |
| 동시 제출 | 인스턴스당 HTTP 리뷰 제출 최대 4건. 분석 워커 수와 별개입니다. |
| 인증 요청 | API 키당 분당 120회 |
| 즉시 처리 | AI 없이 파일 5개 이하, 본문 128 KiB 이하이고 실행 자리가 있을 때. 나머지는 대기열로 전달 |
| 규칙 분석 | 동시에 2건, 분석 JVM 제한 시간 15초 |
| 로컬 AI | 작업당 최대 6회 호출, 모델 처리 시간 120초, 호출당 추정 4,096토큰 한도, 기본 신뢰도 하한 0.7 |
| AI 사용량과 캐시 | 키별 UTC 월 100만 토큰, 프로세스 메모리 캐시 30분 |

변경할 설정의 이름은 [Compose 기본 구성](compose.review.yml)과 [README 제한과 보존 정책](README.md#제한과-보존-정책)에서 확인하세요. 예를 들어 분당 요청 수는 `REVIEW_REQUESTS_PER_MINUTE`, 결과 보관 시간은 `REVIEW_RETENTION_HOURS`입니다. 로컬 설정에 반영한 뒤 `Start`로 재적용합니다. 보관 기간을 줄이면 과거 기록도 정리 대상이 될 수 있습니다.

### 코드 수정 후 검증

- 웹과 API를 Docker로 확인하려면 `Start`로 다시 빌드한 다음 고정 예제와 직접 수정한 파일을 확인합니다. AI 연동을 변경했다면 `Test`도 실행합니다.
- 개발 PC에서 전체 Maven 검증을 실행하려면 JDK 17, Maven, Docker를 준비합니다. 루트 라이브러리를 먼저 설치한 뒤 리뷰 서비스 테스트를 실행합니다. 통합 테스트는 Testcontainers로 별도의 임시 PostgreSQL을 사용합니다.

```powershell
mvn install
if ($LASTEXITCODE -ne 0) { throw '코어 빌드 실패' }
mvn -f review-api/pom.xml verify
```

## 정확도와 회귀 테스트

실행 상태만 확인하려면 `review-local.ps1 Test`로 충분합니다. 규칙 수정 전후의 오탐과 미탐을 비교하려면 위 Maven 빌드를 마친 뒤 Python 3.11 이상으로 필요한 검사를 선택하세요.

| 목적 | 저장소 루트에서 실행할 명령 |
|---|---|
| 규칙 29개의 자체 예제 58건 확인 | `python tools/evaluation/evaluate.py --quick` |
| SQL 규칙을 제거한 임시 클래스에서 검사 실패까지 확인 | `python -m unittest discover -s tools/evaluation -v` |
| 공개 정답 표본과 JDK·CPython 재평가 | `python tools/evaluation/evaluate.py` |
| 별도 Ollama 컨테이너에서 모델 2종과 프롬프트 2종도 재측정 | `python tools/evaluation/evaluate.py --llm isolated` |

전체 실행은 [정확도 보고서](docs/evaluation.md)와 `target/evaluation-candidate.json`을 갱신합니다. 기본 실행은 AI 실측값을 재사용합니다. `--llm isolated`는 모델을 새로 받습니다. 기존 모델을 재사용하는 방법과 기준선 변경 절차는 [평가 안내서](tools/evaluation/README.md)에 있습니다. [기준선](tools/evaluation/baseline.json)은 자동으로 바뀌지 않습니다.

결과를 볼 때는 **놓친 결함(FN)**과 **정상 코드에 남긴 지적(FP)**을 함께 확인하세요. 공개 정답 표본과 자체 예제는 별도로 집계합니다. JDK와 CPython에는 개별 정답이 없어 지적 건수의 변화만 비교합니다. AI 비교는 조합별로 결함 6건과 수정 사례 6건을 사용하므로 실제 프로젝트의 정확도는 별도로 확인해야 합니다.

## 운영 배포 전 검증

Docker Desktop이 실행 중인 상태에서 Python 3.11 이상으로 다음 명령을 실행합니다. 기존 `code-review-local`과 분리된 임시 프로젝트가 만들어지며 운영 서버에는 배포하지 않습니다.

```powershell
python tools/check-production.py
```

검사기는 임시 키와 임의 포트로 API와 PostgreSQL을 시작합니다. 실행 사용자·자원 한도, 키 분리, 대용량·중첩 요청 거부, 정상 요청과 비동기 처리, 임시 DB 중단 후 복구, 로그·지표에 테스트 문자열이 남는지 확인합니다. 마지막에 `PASS`가 나오면 성공입니다. 임시 프로젝트와 해당 DB 볼륨은 검사 후 정리합니다.

실제 배포는 [운영 안내서](docs/operations.md)의 필수 환경 변수와 [운영 Compose](compose.prod.yml)를 사용합니다. 운영 예시는 API와 워커 전체에 CPU 2개 분량과 메모리 2 GiB를 할당하고 로컬 모델 서버는 포함하지 않습니다. 외부 접근 주소와 GitHub App 등록은 별도 설정입니다.

[프로젝트 README](README.md) · [설계 및 구현 기록](docs/review-api-design.md) · [OpenAPI 명세](review-api/src/main/resources/static/openapi.yaml)
