# 리뷰 API 운영 및 장애 대응 안내서

[기본 Compose](../compose.review.yml)에 [운영 설정](../compose.prod.yml)을 겹쳐 단일 서버에서 API와 PostgreSQL을 실행합니다. 로컬 개발에는 [로컬 사용 안내서](../local-review-guide.md)를 사용하세요. 운영 프로젝트 이름과 포트를 따로 지정하면 기존 로컬 DB와 독립된 볼륨이 만들어집니다.

## 1. 배포 전 확인

저장소 루트에서 Docker Compose와 Python 3.11 이상으로 다음 명령을 실행합니다. 임시 키, 임의 포트, 별도 DB로 기동합니다. 동기·비동기 요청과 한도, DB 중단 후 복구, 로그에 테스트용 문자열이 남는지 검사한 뒤 임시 프로젝트와 임시 볼륨을 정리합니다.

```powershell
python tools/check-production.py
```

운영 서버에서는 비밀 관리 도구를 이용해 아래 필수값을 배포 프로세스의 환경 변수로 주입합니다. 별도 환경 파일을 쓰는 경우에는 저장소 밖의 운영 계정 전용 경로에 보관하세요. 일반 API 키와 모니터링 키는 서로 다른 난수로 생성하고 원본은 각 호출자에게만 전달합니다. 서버에는 공백·개행 없이 계산한 SHA-256 소문자 16진수 해시를 전달합니다. [키 생성 예제](../README.md)에서 사용한 방법을 키마다 적용할 수 있습니다.

다음 예시는 Windows PowerShell에서 운영 환경 파일을 별도로 준비한 경우입니다. 현재 셸에 같은 이름의 환경 변수가 있으면 파일보다 먼저 적용되므로 로컬 설정이 섞이지 않게 하세요.

```powershell
$ops = @("compose", "-p", "code-review-prod", "--env-file", "C:\ProgramData\CodeReview\production.env",
         "-f", "compose.review.yml", "-f", "compose.prod.yml")
docker @ops config --quiet
docker @ops up -d --build --wait
docker @ops ps
$api = "http://127.0.0.1:18081/v1"
Invoke-RestMethod "$api/health"
```

위 예시는 파일에 `REVIEW_PORT=18081`을 설정합니다. 외부 시스템은 조직에서 관리하는 인증된 HTTPS 진입점을 통해 연결하고 API 포트와 DB는 직접 공개하지 마세요. 운영 예시는 호스트 루프백에만 바인딩합니다. TLS 인증서, 외부 도메인과 SSO는 구성하지 않습니다. 프록시에서도 요청 본문·헤더·쿼리 로깅을 끄고 전체 수신 시간과 본문 크기를 제한하세요.

### 환경 변수

| 변수 | 운영 예시 또는 기본값 | 역할 |
|---|---|---|
| `REVIEW_PORT` | 18081 권장, 기본 8081 | 호스트 루프백 포트. 컨테이너 내부 8081 |
| `REVIEW_DB_PASSWORD` | 필수 | 새 PostgreSQL 볼륨의 review 계정 암호. API와 DB 모두에 주입 |
| `REVIEW_KEY_HASHES` | 필수 | 리뷰 API 키별 SHA-256 해시를 쉼표로 구분 |
| `REVIEW_METRICS_KEY_HASH` | 운영 필수 | 지표 전용 키 해시 1개. 리뷰 키와 같으면 시작 실패. 기본 Compose에서는 미설정 시 404 |
| `REVIEW_QUEUE_KEY` | 필수 | 비동기 대기열용 32바이트 난수의 64자리 16진수. 재기동 시 유지 |
| `REVIEW_REQUESTS_PER_MINUTE` | 120 | 키별 분당 허용량. 결과 조회와 지표 조회도 각각 해당 키에 합산 |
| `REVIEW_MAX_FILES` / `REVIEW_MAX_FILE_BYTES` / `REVIEW_MAX_BODY_BYTES` | 50 / 1048576 / 4194304 | 요청별 파일 수, 파일당 UTF-8 바이트, JSON 본문 바이트 |
| `REVIEW_SYNC_FILES` / `REVIEW_SYNC_BYTES` | 5 / 131072 | 하나라도 초과하거나 실행 슬롯이 없으면 202. AI 요청은 항상 비동기 |
| `REVIEW_WORKERS` / `REVIEW_TIMEOUT_MS` | 운영 2개 고정 / 15000 | 동기·비동기가 공유하는 분석 슬롯과 각 워커의 규칙 분석 시간 |
| `REVIEW_QUEUE_TTL_SECONDS` | 300 | 큐에 저장된 암호문 유효 시간 |
| `REVIEW_DELETE_ON_CLAIM` | 운영 true, 기본 false | 작업 인수 시 DB 원본 삭제. 장애 후 원본 재사용 불가 |
| `REVIEW_RETENTION_HOURS` | 168 | 완료·실패 결과 보존 시간. GitHub 작업은 설치·저장소별 정책 우선 |
| `REVIEW_WEBHOOK_URL` / `REVIEW_WEBHOOK_SECRET` | 미설정 | 선택적 완료 통지 HTTPS 주소와 32자 이상 별도 서명 키 |
| `REVIEW_LLM_LOCAL_URL` / `REVIEW_LLM_LOCAL_MODEL` | 미설정 / qwen2.5-coder:1.5b | 별도 로컬 모델 서버 주소와 모델. 운영 예시에 Ollama 컨테이너는 없음 |
| `REVIEW_LLM_CLOUD_TOKEN` / `REVIEW_LLM_CLOUD_MODEL` / `REVIEW_LLM_CLOUD_KEYS` | 미설정 | 외부 모델 토큰, 모델명, 허용된 키 해시. 토큰은 서버 비밀 관리 도구에서 주입 |
| `REVIEW_LLM_MONTHLY_TOKENS` / `REVIEW_LLM_MONTHLY_MICROS` | 1000000 / 0 | 키별 UTC 월 예산. 금액 단위는 마이크로달러 |
| `REVIEW_LLM_INPUT_MICROS` / `REVIEW_LLM_OUTPUT_MICROS` | 0 / 0 | 입력·출력 각 1,000토큰당 마이크로달러. 클라우드는 실제 계약 단가 설정 필요 |
| `REVIEW_LLM_TIMEOUT_SECONDS` / `REVIEW_LLM_MAX_CALLS` / `REVIEW_LLM_MAX_TOKENS` | 120 / 6 / 4096 | 리뷰의 모델 처리 시간·호출 횟수·호출당 토큰 상한 |
| `REVIEW_LLM_CONTEXT_LINES` / `REVIEW_LLM_CONFIDENCE` / `REVIEW_LLM_BLOCK` / `REVIEW_LLM_CACHE_MINUTES` | 3 / 0.7 / false / 30 | 주변 줄·채택 기준·실패 판정 반영·메모리 캐시 시간. 캐시는 0으로 비활성화 |
| `REVIEW_GITHUB_APP_ID` / `REVIEW_GITHUB_WEBHOOK_SECRET` / `REVIEW_GITHUB_PRIVATE_KEY_FILE` | GitHub App 사용 시 필수 | App ID, 전용 서명 비밀값, 저장소 밖 PKCS#8 PEM의 절대 경로 |

DB는 Compose 내부 `jdbc:postgresql://db:5432/reviews`, 사용자 `review`입니다. 기본 파일이 URL과 DB 초기화 계정을 지정합니다. 기존 DB 암호를 변경할 때는 DB 계정과 배포 환경 값을 함께 갱신해야 합니다. 대기열 키는 기존 작업을 비운 뒤 교체하세요. API 키 교체 시 키 해시가 달라지면 기존 키의 리뷰 기록을 새 키로 조회할 수 없습니다.

GitHub App을 쓸 때는 [설치 안내](github-app.md)에 따라 `$ops += @("-f", "compose.github.yml")`을 실행한 뒤 기동합니다. PEM은 `/run/secrets/github-app.pem`으로 마운트되며 컨테이너 UID 10001이 읽을 수 있어야 합니다. GitHub App과 완료 통지에는 각기 다른 서명 키를 사용하세요. 키를 이미지, Git, 프런트엔드, 명령행 인자에 넣지 마세요. 환경 변수도 Docker 관리 권한이 있으면 조회할 수 있으므로 전체 inspect 결과나 Compose 설정을 티켓에 복사하지 마세요.

## 2. 자원과 데이터 보존

- API는 UID/GID 10001, 읽기 전용 루트, 실행 불가 임시 공간 64 MiB로 동작합니다. API와 워커를 합쳐 CPU 2개 분량, 메모리 2 GiB, 프로세스·스레드 192개로 제한합니다. DB는 별도 CPU 1개 분량과 메모리 1 GiB를 사용합니다. [Compose 서비스 설정](https://docs.docker.com/reference/compose-file/services/)을 참고하세요.
- API의 JVM 힙은 512 MiB, 분석 자식 JVM은 각각 256 MiB입니다. 각 워커는 JVM에 CPU 1개로 인식시키고 시간 초과 시 종료합니다. 실제 CPU 할당량은 컨테이너 전체에 적용됩니다. 분석기는 제출된 코드를 실행하지 않습니다.
- 인스턴스당 HTTP 리뷰 제출을 동시에 4개까지 처리합니다. JSON 구조 문자 16,384개, 파서 중첩 64단계, Java·Python의 괄호와 들여쓰기 합계 128단계를 제한합니다. 문자열과 주석 안의 괄호는 제외합니다.
- 동기 요청은 DB에 원본을 쓰지 않습니다. 비동기 요청은 대기하는 동안 암호화해 저장합니다. 운영 기본값은 워커 인수와 같은 SQL에서 암호문을 제거합니다. 이때부터 원본은 처리 중인 프로세스 메모리에만 남습니다. false이면 규칙 분석 후 AI 호출 직전 또는 작업 종료 시 제거하고 원본 유효 기간에 워커 오류를 최대 3회까지 시도합니다.
- 만료 대기열과 중단 작업은 약 1초 간격으로 정리합니다. 결과는 보존 기간이 끝나면 조회에서 제외하고 약 60초 간격으로 DB에서 삭제합니다. 요청 한도 기록은 30일 후 삭제합니다. 월별 AI 예산 원장과 설치 정책은 리뷰 결과 삭제 대상에서 제외됩니다.
- DB 행에서 삭제해도 이전 백업과 WAL에는 남을 수 있습니다. 파일 경로, 저장소명, 지적 및 AI 응답도 민감 정보로 관리하세요. 백업 접근권한과 보존 기간은 별도로 지정합니다. 외부 모델과 GitHub 게시물은 각 서비스의 보존 정책도 적용됩니다.

## 3. 모니터링

리뷰 키와 분리한 모니터링 원본 키를 수집기의 환경 변수에 주입합니다. 모니터링 요청을 외부 프록시에서 허용할 필요는 없습니다.

```powershell
$headers = @{"X-API-Key" = $env:MONITOR_KEY}
Invoke-RestMethod "$api/metrics" -Headers $headers | ConvertTo-Json -Depth 4
```

| 항목 | 해석 |
|---|---|
| `httpSinceStart` | 인스턴스 기동 후 API와 GitHub 웹훅 요청 수, 4xx 및 5xx 수, 5xx 비율, 평균 시간(ms). 상태·지표·정적 파일 제외 |
| `reviewsLastHour` | DB의 지난 1시간 종료 작업 수, 실패 수, 그중 시간 초과 수, 실패 비율, 대기 포함 평균 시간(ms). 규칙이 문제를 발견한 정상 완료는 성공으로 집계 |
| `llmMonth` | UTC 월 시작일, 모든 키의 토큰과 비용 합계. 처리 중 예약 포함. 1,000,000 마이크로달러가 1 USD이며 공급자 청구서는 별도 확인 |

비율은 0~1입니다. 202는 접수 성공이므로 작업 실패율을 함께 보세요. 운영 로그는 시각, 등급, 로거 이름만 기록하고 메시지·스택·본문·헤더는 출력하지 않습니다. 장애 문의에는 시각, 상태 코드, 오류 코드와 필요한 작업 ID만 전달하세요. [OWASP 로깅 가이드](https://cheatsheetseries.owasp.org/cheatsheets/Logging_Cheat_Sheet.html)도 참고하세요.

## 4. 장애 시 확인 순서

1. **연결 확인** — `docker @ops ps`와 `Invoke-RestMethod "$api/health"`를 실행합니다. 네트워크 오류라면 포트와 프록시를 확인합니다. 503이면 먼저 `docker @ops exec -T db pg_isready -U review -d reviews`로 DB를 확인합니다. 저장 공간, 볼륨, 계정 설정을 점검한 후 DB를 복구하고 상태가 200으로 돌아오는지 확인합니다.
2. **인증과 과부하 구분** — 401은 키 종류와 등록 해시, 429는 키별 분당 사용량을 확인합니다. 413은 파일·본문·구조·중첩 상한에 맞게 요청을 분리합니다. `SUBMISSION_BUSY`이면 동시 요청을 줄이고 대기 후 재시도합니다. 202를 이미 받은 작업은 같은 ID로 조회합니다.
3. **분석 지연 확인** — `docker stats --no-stream`으로 메모리와 CPU를 보고 `docker @ops logs --tail 80 review-api`에서 발생 시각을 대조합니다. 504나 `timed_out` 증가 시 파일을 나누고 모델을 끈 규칙 검사로 재현합니다. `PAYLOAD_EXPIRED`나 `WORKER_LOST`인 작업은 원인을 해소한 뒤 원본으로 새 요청을 제출합니다.
4. **AI만 실패할 때** — 결과의 `llm.status`와 `llm.reason`, 월별 원장, 모델 서버 연결, 허용 키와 단가를 확인합니다. 필요하면 `options.llm=off`로 규칙 검토를 유지합니다. 클라우드로 자동 전환하지 않습니다.
5. **복구와 롤백** — 유입을 줄이고 대기열을 비운 뒤 마지막 정상 버전의 이미지와 호환되는 스키마를 확인합니다. 해당 버전의 배포 디렉터리에서 같은 프로젝트 이름·환경 파일로 `docker @ops up -d --build --wait`를 실행합니다. 상태 조회와 작은 리뷰, 결과 조회를 다시 확인하세요. DB 복구가 필요하면 접근이 제한된 별도 볼륨에 백업을 복원해 먼저 검증합니다. 운영 볼륨 삭제 옵션은 사용하지 마세요.

## 5. 의존성 및 배포 검사

[Dependabot](../.github/dependabot.yml)이 매주 두 Maven 프로젝트, Dockerfile과 GitHub Actions의 버전 업데이트를 확인합니다. 저장소의 Dependency graph, Dependabot alerts와 security updates도 활성화하세요. [GitHub 보안 업데이트 안내](https://docs.github.com/en/code-security/dependabot/dependabot-security-updates/about-dependabot-security-updates)를 참고하세요.

[운영 CI](../.github/workflows/operations.yml)는 PR에 새로 포함되는 high 이상 취약 의존성을 [Dependency Review](https://docs.github.com/en/code-security/supply-chain-security/understanding-your-software-supply-chain/about-dependency-review)로 검사합니다. 비공개 저장소는 해당 기능의 사용 권한과 설정을 확인하세요. PR·main 푸시·수동 실행에서 API 통합 테스트와 운영 Compose 검증을 수행합니다. 배포와 비밀값 등록은 자동화하지 않습니다.
