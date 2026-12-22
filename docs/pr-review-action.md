# GitHub Actions로 PR 변경 줄 검토하기

[Action 정의](../action.yml) · [이 저장소의 워크플로](../.github/workflows/code-review.yml) · [실행 코드와 테스트](../tools/pr_review/) · [리뷰 API 안내](../local-review-guide.md)

기본 모드는 GitHub의 Linux 러너에서 Docker로 Java와 Python을 검사합니다. 별도 서버나 API 키 없이 시작할 수 있습니다. API 모드를 선택하면 기존 리뷰 서비스가 규칙 검사와 로컬 모델 검토를 함께 수행합니다. 두 모드 모두 바뀐 줄의 문제를 찾아 사람이 검토하도록 돕습니다.

## 이 저장소에서 시작하기

1. `action.yml`, `.github/workflows/code-review.yml`, `tools/pr_review/`, 변경한 코어와 테스트를 기준 브랜치에 먼저 반영합니다. 워크플로가 기준 브랜치의 Action을 실행하므로 처음 도입하는 PR 자체에는 해당 파일이 아직 없을 수 있습니다.
2. 저장소에서 Actions 실행을 허용합니다. 같은 저장소의 PR에 리뷰를 게시하려면 워크플로에서 요청한 쓰기 권한을 저장소와 조직 정책이 허용해야 합니다. GitHub Code Scanning을 사용할 수 없는 저장소는 Actions 변수 `CODE_ANALYZER_SARIF=false`를 설정합니다. 이때도 SARIF 파일을 실행 결과에서 받을 수 있습니다.
3. 새 PR을 열거나 변경을 푸시합니다. `opened`, `synchronize`, `reopened`, `ready_for_review` 이벤트에서 실행됩니다. 같은 PR의 이전 실행이 남아 있으면 취소합니다.
4. **Actions → Code Analyzer**에서 검사한 파일 수, 생략 사유, 오류 파일, 심각도별 규칙·AI 건수를 확인합니다. 결과 파일은 기본 7일간 보관합니다. `report.json`은 검토 요약과 지적 사항, `review.sarif`는 규칙 결과입니다. 대상 파일이 없으면 요약만 생성합니다.
5. **Conversation**의 요약 댓글과 **Files changed**의 해당 줄을 확인합니다. `fail-on` 기준 이상이면 분석 체크가 실패합니다. 실제 병합 차단이 필요하면 저장소의 브랜치 규칙에서 분석 체크를 필수로 지정합니다.

### 저장소 설정

저장소 **Settings → Secrets and variables → Actions**에서 지정합니다. 기본 로컬 검사에는 변수를 등록할 필요가 없습니다.

| 구분 | 이름 | 값 |
|---|---|---|
| Variable | `CODE_ANALYZER_MODE` | `local` 또는 `api`. 기본은 `local` |
| Variable | `CODE_ANALYZER_FAIL_ON` | `low`, `medium`, `high`, `critical`. 생략 시 기준 브랜치의 설정을 따르며 설정도 없으면 `high` |
| Variable | `CODE_ANALYZER_SARIF` | 예시 워크플로에서 `false`이면 GitHub 업로드 생략 |
| Variable | `CODE_ANALYZER_URL` | API 모드에서 러너가 접근 가능한 서버 주소. 예시는 `https://review.example.org`이며 뒤에 `/v1`을 붙이지 않습니다. |
| Secret | `CODE_ANALYZER_KEY` | 해당 저장소 전용 리뷰 API 원본 키. GitHub 토큰과 별개입니다. |

**PC에서 실행한 `127.0.0.1:8081`은 GitHub 호스팅 러너에서 접근할 수 없습니다.** 러너의 루프백 주소는 러너 자신을 가리킵니다. API 모드에는 러너가 접근 가능한 HTTPS 서비스가 필요합니다. HTTP는 같은 머신의 루프백 테스트만 허용합니다. DB와 Ollama 포트를 외부에 열 필요는 없습니다.

API 모드에서는 변경 후 파일 전체와 변경 패치, 저장소 식별자, base와 head SHA, 기준 브랜치의 규칙 설정을 `POST /v1/reviews`로 보냅니다. `scope=changed`, `llm=local`을 사용하며 대기 중인 작업은 3초 간격으로 조회합니다. 완료 후 같은 키로 규칙 SARIF를 받습니다. 키 누락, 서비스 오류, 조회 시간 초과는 실행 오류입니다. 모델만 일부 실패하면 규칙 결과를 유지하고 AI 상태와 생략 사유를 표시합니다.

## Action 입력과 출력

다른 프로젝트에서는 워크플로의 `uses: ./` 세 곳을 `uses: kkami121/Compiler_in_Java@검증한커밋SHA`로 교체합니다. 이 기능이 포함된 커밋이 GitHub에서 접근 가능해진 후 실제 40자리 커밋 SHA를 사용하세요. 분석할 저장소는 그대로 기준 브랜치 커밋을 체크아웃합니다. 분석 단계는 전체 Git 이력(`fetch-depth: 0`)을 사용합니다. Linux, Git, Python 3.10 이상과 로컬 모드용 Docker가 필요합니다.

| 입력 | 기본값 | 설명 |
|---|---|---|
| `mode` | `local` | Docker CLI 검사 또는 `api` 사용 |
| `api-url` | 빈 값 | 리뷰 API 기본 주소 |
| `api-key` | 빈 값 | API 모드에서만 Secret으로 전달 |
| `github-token` | `github.token` | 현재 작업의 GitHub Actions 토큰. 댓글 중복 확인은 기본 봇 계정을 사용합니다. |
| `fail-on` | 기준 브랜치 설정 또는 `high` | 체크 실패를 정하는 최소 심각도 |
| `max-comments` | `20` | 실행당 새 줄 댓글 상한, 0~50. 0이면 요약만 게시 |
| `phase` | `all` | `all`은 분석·댓글·SARIF 게시 후 기준을 적용합니다. 예시에서는 권한 분리를 위해 `analyze`, `comments`, `sarif`를 각 작업에서 호출합니다. |

분석의 출력은 `directory`(결과 폴더), `failed`(기준 초과 여부), `publish`(게시 허용 여부), `scannable`(실제 검사 파일 존재 여부)입니다. `phase=analyze`만 사용할 때는 결과를 보관한 뒤 `failed == 'true'`인 경우 명시적으로 실패시켜야 합니다. 후속 두 작업은 같은 실행의 결과를 `${{ runner.temp }}/code-analyzer-results`에 내려받습니다. 실패 기준에 걸려도 두 게시 작업은 진행됩니다.

## 권한과 포크 PR

| 작업 | 권한 | 목적 |
|---|---|---|
| `analyze` | `contents: read` | 기준 브랜치와 PR 커밋 조회, 결과 파일 생성 |
| `comments` | `contents: read`, `pull-requests: write` | 최신 SHA 확인, 줄 리뷰와 요약 게시 |
| `code-scanning` | `contents: read`, `pull-requests: read`, `security-events: write` | 최신 PR 확인, SARIF 업로드와 처리 상태 조회 |

- 포크와 Dependabot PR은 `api`로 설정해도 로컬 모드로 전환합니다. 리뷰 API 키 전달과 쓰기 작업을 생략하고 실행 요약과 결과 파일을 남깁니다. 권한 정책에 따라 포크에서 온 작업은 실행 전 승인이 필요할 수 있습니다.
- [GitHub의 PR 이벤트 권한 안내](https://docs.github.com/en/actions/reference/workflows-and-actions/events-that-trigger-workflows#pull_request_target)를 참고하세요. `pull_request_target`은 기준 저장소 권한으로 실행되어 PR 코드나 설정을 잘못 실행할 때 비밀값 노출 위험이 있어 사용하지 않습니다.
- 분석 스크립트는 PR head를 체크아웃하지 않습니다. 공통 조상부터 head까지 Git 객체를 비교하고 일반 파일의 내용만 임시 폴더에 복사합니다. CLI 컨테이너는 네트워크 없이 읽기 전용으로 실행합니다. 워크플로와 기준 브랜치의 Action, Dockerfile, 설정 변경은 별도로 검토하세요.
- API 키는 분석 단계에만 전달합니다. 모델과 파일 경로에서 온 문자열은 댓글에 일반 텍스트로 표시합니다. 결과에는 경로와 모델 응답이 포함될 수 있으므로 실행 결과 접근 권한과 보관 기간을 검토하세요.

## 검사 범위와 결과 읽기

- `.java`, `.py`, `.pyw`의 UTF-8 파일을 검사합니다. 요청당 최대 50개, 파일당 1 MiB, 패치를 포함한 요청은 4 MiB 이내로 여유를 두고 제한합니다. 바이너리·심볼릭 링크·삭제·추가 줄 없는 변경·미지원 파일과 한도 초과 파일은 생략 목록에 표시합니다. 검사 파일이 0건이면 안전 판정을 내리지 않습니다.
- 새 파일은 전체를, 수정 파일은 새로 추가하거나 바꾼 줄을 대상으로 합니다. 전체 파일에서 규칙을 분석한 뒤 변경 줄과 겹치는 지적만 남깁니다. 여러 줄에 걸친 문제는 첫 번째 변경 줄에 표시합니다. AI 의견은 시작 줄이 바뀐 경우에만 댓글로 사용합니다.
- 같은 저장소의 PR에는 `[규칙 sql-injection · CWE-89]`와 `[AI 리뷰 · 신뢰도 0.8]`처럼 출처를 구분합니다. 기본 통과 조건에는 규칙만 반영합니다. 서버에서 `REVIEW_LLM_BLOCK`을 별도로 켠 경우 API가 반환한 실패도 반영합니다.
- 게시 전 최신 PR의 base와 head가 분석한 값과 일치하는지 확인합니다. 기본 봇이 게시한 기존 줄 댓글은 fingerprint로 중복을 걸러내고, PR 요약은 같은 댓글을 갱신합니다. 파일 이름이나 지적 내용이 바뀌면 새 지적으로 처리될 수 있습니다. 해결된 과거 줄 댓글을 자동 삭제하지 않습니다.
- 줄 댓글 상한을 넘거나 GitHub가 위치를 거부한 경우 요약에 위치를 남깁니다. 심각도별 수는 새 댓글 수가 아닌 이번 분석 전체 기준입니다. [PR 리뷰 API](https://docs.github.com/en/rest/pulls/reviews#create-a-review-for-a-pull-request)와 [요약 댓글 API](https://docs.github.com/en/rest/issues/comments)를 사용합니다.
- [Code Scanning REST API](https://docs.github.com/en/rest/code-scanning/code-scanning#upload-an-analysis-as-sarif-data)에 PR head SHA를 지정해 규칙 SARIF만 전송합니다. GitHub가 처리한 결과까지 확인합니다. 업로드가 거절되면 게시 작업의 권한과 저장소의 Code Scanning 사용 가능 여부를 확인하세요.

### 규칙 설정과 억제

기준 브랜치 루트의 [`.codeanalyzer.json` 설정](../README.md#설정-파일)을 사용합니다. 변경 대상 PR에서 설정을 바꿔도 그 PR의 검사에는 적용되지 않습니다. `fail-on` 입력이 설정 파일의 `failOn`보다 우선합니다.

오탐을 확인한 경우에만 해당 줄의 주석에 사유와 함께 `# noqa`, `# nosec`, `// NOSONAR` 또는 `codeanalyzer: ignore`를 사용하세요. 해당 줄의 규칙 지적이 함께 억제될 수 있습니다. AI 의견의 생략은 보장하지 않습니다. 요약에 표시되는 억제 후보 수는 추가 줄의 문자열을 기준으로 한 참고치입니다.

```python
api_key = "example-only-value"  # nosec 테스트 전용 가짜 값
```

## 검증 방법

저장소 루트 PowerShell에서 아래 명령을 실행합니다. Docker 테스트는 임시 Git 저장소를 만들고 실제 CLI를 호출합니다. GitHub 게시와 API 대기열 응답은 테스트 대역으로 확인합니다. 실제 GitHub에 글을 쓰지 않습니다.

```powershell
mvn test
docker build -t code-analyzer:pr-test .
$env:CODE_ANALYZER_TEST_IMAGE = 'code-analyzer:pr-test'
python -m unittest discover -s tools/pr_review -v
```

실제 저장소 연동을 검증할 때는 테스트용 브랜치의 Python 파일에 아래 두 줄을 추가합니다. 실행할 필요는 없습니다.

```python
cursor.execute("SELECT * FROM users WHERE id = " + user_id)
api_key = "demo-4d2K9x"
```

같은 저장소의 테스트 PR에서 두 변경 줄에만 규칙 댓글이 생성되고 요약 한 건, 기본 `high` 체크 실패, Code Scanning 처리 성공을 확인합니다. 두 줄 위에 빈 줄만 추가해 다시 푸시한 뒤 규칙 댓글이 중복되지 않고 요약의 커밋 정보가 바뀌는지 확인합니다.
