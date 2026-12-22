# GitHub App으로 여러 저장소의 PR 검토하기

[데이터 처리 방침](github-app-privacy.md) · [로컬 서버 안내](../local-review-guide.md) · [OpenAPI](../review-api/src/main/resources/static/openapi.yaml) · [App용 Compose 설정](../compose.github.yml)

GitHub App은 설치한 저장소의 PR을 한 대의 `review-api` 서비스에서 처리합니다. 저장소마다 워크플로를 복사할 필요가 없습니다. 한 저장소에서 별도 서버 없이 시험하려면 [5단계 Action](pr-review-action.md)을 사용하세요. 같은 저장소에 두 방식을 동시에 켜면 각 봇이 별도로 검토합니다.

## 1. 사전 준비

- GitHub.com에서 접근할 수 있는 HTTPS 주소를 준비하고 **POST `/github/webhook` 경로만** 리뷰 서버로 전달합니다. 예를 들어 공개 주소가 `https://review.example.org`이면 Webhook URL은 `https://review.example.org/github/webhook`입니다. 프록시에서 원본 본문을 재작성하거나 서명 헤더를 제거하지 마세요.
- Windows 로컬 설정의 `127.0.0.1:8081`은 현재 PC에서만 열립니다. GitHub가 이 주소에 직접 접속할 수 없습니다. DB, Ollama, 웹 화면과 일반 리뷰 API를 함께 외부에 공개할 필요가 없습니다.
- App 기능은 기본적으로 꺼져 있습니다. 최초 설치 시 AI 전송도 꺼져 있습니다. 리뷰 서비스와 PostgreSQL은 필요합니다. Ollama는 로컬 모델을 사용할 때 필요합니다.

## 2. GitHub App 등록과 권한

GitHub 계정 또는 조직 설정에서 **Developer settings → GitHub Apps → New GitHub App**을 엽니다. 이름, 홈페이지, Webhook URL을 입력합니다. Webhook을 활성화하고 다른 키와 구분되는 임의의 긴 Webhook secret을 지정합니다. 본 서비스의 최소 길이는 32자입니다. 구독 이벤트는 **Pull request**를 선택합니다. 설치 수명 주기는 `installation` 이벤트로 처리합니다. 사용자 OAuth 인증은 사용하지 않습니다.

| Repository permissions | 권한 | 이유 |
|---|---|---|
| Metadata | Read-only | 저장소와 설치 대상 식별 |
| Contents | Read-only | 기준 브랜치의 설정 파일과 변경 후 Git blob 조회 |
| Pull requests | Read and write | PR 상태·파일·기존 댓글 조회 및 줄 리뷰 게시 |
| Checks | Read and write | Check Run 생성, 재시도 시 기존 체크 식별, 요약과 파일 주석 갱신 |

코드 푸시 권한, 저장소 관리 권한, 조직 관리 권한, 별도 Issues 쓰기 권한은 요청하지 않습니다. 설치할 때는 먼저 테스트 저장소 하나만 선택하세요. 서버는 매 처리 단계에서 해당 저장소 ID 하나로 제한한 [설치 토큰](https://docs.github.com/en/rest/apps/apps#create-an-installation-access-token-for-an-app)을 발급합니다.

## 3. 키와 실행 설정

등록 화면의 **App ID**와 **Generate a private key**로 내려받은 PEM이 필요합니다. App ID는 숫자입니다. 별도의 Client secret이나 개인 액세스 토큰은 사용하지 않습니다.

Windows에서는 [로컬 서버 시작](../local-review-guide.md#시작과-종료)을 먼저 한 번 실행하세요. 아래 예시는 PowerShell과 Git for Windows에 포함된 OpenSSL을 사용합니다. 원본 PEM 경로를 실제 다운로드 경로로 바꿉니다.

```powershell
$dir = Join-Path $env:LOCALAPPDATA 'CodeAnalyzerReview'
$sourcePem = Join-Path $env:USERPROFILE 'Downloads\your-github-app.private-key.pem'
$targetPem = Join-Path $dir 'github-app.pk8.pem'
& 'C:\Program Files\Git\usr\bin\openssl.exe' pkcs8 -topk8 -nocrypt -in $sourcePem -out $targetPem
if ($LASTEXITCODE -ne 0) { throw 'PEM 변환 실패' }
$targetPem.Replace('\','/')
```

GitHub가 제공하는 [PKCS#1 개인 키](https://docs.github.com/en/apps/creating-github-apps/authenticating-with-a-github-app/managing-private-keys-for-github-apps)를 Java에서 읽을 수 있는 [PKCS#8 형식](https://docs.openssl.org/3.0/man1/openssl-pkcs8/)으로 변환합니다. 결과는 암호화되지 않은 키이므로 원본과 변환본 모두 접근 권한을 제한하세요. 키 내용을 콘솔에 출력하거나 Git에 추가하지 마세요.

`%LOCALAPPDATA%\CodeAnalyzerReview\github.env`에 다음 세 항목을 작성합니다. 경로는 위 명령에서 출력한 절대 경로로 교체합니다. Webhook secret은 GitHub 등록 화면의 값과 같아야 합니다.

```dotenv
REVIEW_GITHUB_APP_ID=123456
REVIEW_GITHUB_PRIVATE_KEY_FILE=C:/Users/USER/AppData/Local/CodeAnalyzerReview/github-app.pk8.pem
REVIEW_GITHUB_WEBHOOK_SECRET='REPLACE_WITH_A_DEDICATED_RANDOM_SECRET'
```

프로젝트 루트에서 실행합니다.

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\tools\review-local.ps1 Start -GitHubApp
Invoke-RestMethod 'http://127.0.0.1:8081/v1/health'
```

- App을 사용하려면 재빌드할 때도 `Start -GitHubApp`을 지정합니다. 일반 `Start`는 App을 비활성화합니다. 중지는 기존 `Stop`을 사용합니다.
- 직접 Compose를 사용하는 서버에서는 기존 리뷰 API 환경 변수에 위 세 값을 추가하고 `docker compose -f compose.review.yml -f compose.github.yml up -d --build --wait`로 실행합니다. 컨테이너 사용자 UID 10001이 마운트한 PEM을 읽을 수 있어야 합니다. 개인 키 파일은 이미지에 복사하지 않습니다.
- GitHub App의 **Advanced → Recent deliveries**에서 `ping`을 다시 전달합니다. 요청 형식은 `application/json`입니다. [서명 검증](https://docs.github.com/en/webhooks/using-webhooks/validating-webhook-deliveries)에 성공한 ping은 204입니다. 서버의 `/v1/health`는 API와 DB 상태만 확인합니다. App 키와 설치 권한은 실제 PR 이벤트로 확인하세요.

## 4. 설치와 저장소 설정

**Install App**에서 대상 계정과 저장소를 선택합니다. 별도 설정이 없으면 Java·Python 전체 규칙, 실패 기준 HIGH, AI 전송 끄기, 서비스 기본 보관 시간(168시간)이 적용됩니다.

기준 브랜치 루트에 선택적으로 `.codeanalyzer.yml`을 둡니다. PR 작성자가 현재 검토를 우회하지 못하도록 검토 대상 PR의 base SHA에서 읽습니다. 이 파일은 32 KiB 이내의 YAML 매핑으로 작성하세요.

```yaml
failOn: high
rules:
  sql-injection: critical
  hardcoded-secret: high
  todo-comment: false
exclude:
  - "**/generated/**"
  - "vendor/**"
```

허용 키는 `rules`, `exclude`, `failOn`입니다. 규칙 ID는 기존 [규칙 목록](../README.md#규칙)을 따릅니다. 알 수 없는 설정, 잘못된 YAML과 중복 키는 검토 실패로 처리합니다. 파일이 없으면 기본값을 사용합니다. 5단계 Action의 설정 파일은 `.codeanalyzer.json`입니다.

### 설치·저장소별 AI 정책과 보관 기간

운영자가 PostgreSQL에서 관리합니다. 설치 ID와 저장소 숫자 ID는 GitHub의 PR 이벤트에서 `installation.id`와 `repository.id`로 확인합니다. 첫 기본 검토가 접수된 후에는 아래 조회로도 확인할 수 있습니다.

```powershell
docker exec -it code-review-local-db-1 psql -X -U review -d reviews
```

```sql
SELECT installation_id, repository_id, repository, pr_number, state, check_id
FROM github_reviews ORDER BY available_at DESC LIMIT 20;
```

다음 SQL의 두 ID는 예시입니다. 실제 대상인지 확인한 뒤 해당 설치·저장소 조합에만 적용하세요. 예시는 로컬 AI를 사용하고 결과를 24시간 보관합니다.

```sql
INSERT INTO github_policies (installation_id, repository_id, llm, retention_hours)
VALUES (12345678, 98765432, 'local', 24)
ON CONFLICT (installation_id, repository_id) DO UPDATE
SET llm = excluded.llm, retention_hours = excluded.retention_hours;
```

- `off`는 규칙만, `local`은 서버에 지정한 로컬 모델, `cloud`는 명시적으로 승인한 외부 모델을 사용합니다. 포크 PR은 정책과 관계없이 AI 전송을 끕니다. 보관 기간은 1~8,760시간입니다. 보관 기간은 작업 접수 시, 모델 정책은 파일 수집 시 읽습니다. 이미 처리한 결과에 소급하지 않습니다.
- 로컬 Compose는 클라우드 구성을 비웁니다. 클라우드를 허용하려면 별도 서버에서 [모델과 월 한도](../README.md#선택적-ai-리뷰)를 설정하고, `github:설치ID:저장소ID`의 UTF-8 SHA-256 소문자 16진 해시를 `REVIEW_LLM_CLOUD_KEYS`에 허용해야 합니다. 예를 들어 위 SQL의 식별자는 `github:12345678:98765432`입니다. 이 값은 일반 리뷰 API의 인증용 키로 등록하지 마세요.
- 저장소 YAML로 AI 전송이나 보관 기간을 변경할 수 없습니다. 모델이 허용되지 않거나 실패하면 규칙 결과와 AI 생략 상태를 확인하세요. AI 의견은 기본 통과 기준에 포함하지 않습니다.

## 5. 동작과 한도

1. 서명 검증 후 설치·저장소·PR 번호·base SHA·head SHA가 모두 같은 작업을 보관 기간 내 한 번만 등록합니다. `opened`, `synchronize`, `reopened`를 처리합니다. 응답 202는 접수, 204는 중복·무시·설치 처리, 400은 잘못된 형식, 401은 서명 오류, 413은 2 MiB 초과입니다.
2. 작업자가 설치 토큰으로 현재 PR과 SHA를 확인하고 Check Run을 만듭니다. GitHub에서 변경 목록을 페이지 단위로 조회하고, 파일 경로와 추가된 줄에서 인증·민감값·SQL·동적 실행 관련 패턴을 우선합니다. 이는 검사 순서를 정하는 기준입니다.
3. GitHub가 제공한 blob SHA로 변경 후 파일을 읽습니다. [변경 파일 API](https://docs.github.com/en/rest/pulls/pulls#list-pull-requests-files)의 최대 3,000개와 수집 시간 4분을 적용합니다. 일반 리뷰 기본 한도는 파일 50개, 파일당 1 MiB, 본문 4 MiB입니다. 생략 경로와 사유는 요약에 쓰고, GitHub 목록에 없는 파일은 건수만 표시합니다. 매우 긴 목록은 잘릴 수 있습니다.
4. 기존 리뷰 API의 암호화 대기열, 분석 JVM과 AI 파이프라인을 사용합니다. 처리 후 다시 최신 SHA를 확인합니다. PR이 바뀌었으면 이전 결과를 게시하지 않습니다.
5. [Check Run](https://docs.github.com/en/rest/checks/runs#create-a-check-run)에 요약과 최대 50개 파일 주석을, [PR 리뷰](https://docs.github.com/en/rest/pulls/reviews#create-a-review-for-a-pull-request)에 변경 줄 댓글을 최대 20개 게시합니다. 기존 봇 댓글의 fingerprint를 대조합니다. 검사 대상이 없으면 중립으로 표시합니다. 결과는 GitHub에서 확인합니다. 일반 API 키의 웹 리뷰 기록과 분리됩니다.

## 6. 테스트와 문제 해결

저장소 루트에서 JDK 17과 Docker를 준비한 뒤 `mvn install`, `mvn -f review-api/pom.xml verify`를 실행합니다. 통합 테스트는 임시 PostgreSQL과 모의 GitHub·모델 서버를 사용합니다. 실제 설치 상태는 다음 순서로 확인합니다.

1. 테스트 저장소에만 App을 설치한 다음 새 Python 파일에 테스트용 SQL 조립과 가짜 인증 정보를 추가해 PR을 생성합니다. 실제 인증 정보는 사용하지 마세요.
2. **Checks → Code Analyzer App**에서 요약·줄 주석, **Files changed**에서 해당 줄의 리뷰를 확인합니다.
3. 같은 webhook을 재전송하고 Check Run과 댓글 수가 늘지 않는지 확인합니다. 새 커밋을 푸시하면 새 체크가 생성되고 기존 지적의 댓글 중복은 걸러집니다.
4. 401이면 등록한 Webhook secret과 프록시의 본문 변경 여부를 확인합니다. 403·404이면 설치 대상, App 권한과 키를 확인합니다. Check Run 생성 전 실패한 작업은 `github_reviews.state`에서 확인할 수 있습니다. 일시적인 통신 오류는 15초 간격으로 단계별 최대 3회 시도합니다. 실패 후 같은 이벤트를 재전송해도 중복 처리되므로 설정을 고친 뒤 새 커밋으로 확인하세요.
