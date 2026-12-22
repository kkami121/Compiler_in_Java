# Code Analyzer

Java·Python 코드에서 보안과 품질 문제를 찾아 **문제 위치, 근거, 수정 방법**을 보여줍니다. 웹 화면, REST API, CLI, Java 라이브러리와 GitHub PR에서 사용할 수 있습니다. 제출한 코드를 실행하지 않습니다.

기본 검사는 29개 규칙을 사용합니다. 선택적으로 AI가 변경 줄을 검토하면 규칙 결과와 구분해 표시합니다. 최종 판단은 검토자가 합니다. 작성자를 추정하거나 제출한 코드로 모델을 자동 학습하지 않습니다.

## 시작하기

Windows에서 Docker Desktop을 Linux 컨테이너 모드로 실행한 뒤 저장소 루트에서 다음 명령을 실행하세요.

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\tools\review-local.ps1 Start
if ($LASTEXITCODE -ne 0) { throw '리뷰 서비스 시작 실패' }
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\tools\review-local.ps1 CopyKey
```

[코드 리뷰 화면](http://127.0.0.1:8081/)에서 **API 키 → 연결하기**로 복사한 키를 등록하고 **파일 열기 → 리뷰 실행**을 선택하세요. 예제만 볼 때는 키가 필요 없습니다. 처음 실행하면 Docker가 PostgreSQL과 Ollama도 준비합니다.

| 하려는 일 | 실행 환경과 안내 |
|---|---|
| 내 PC에서 파일이나 Git 변경분 검토 | [로컬 사용·관리 안내서](local-review-guide.md) · [결과 읽는 순서](local-review-guide.md#결과-해석) |
| 다른 프로그램에서 여러 파일 검토 | `8081`의 `POST /v1/reviews` · [요청 예제](#여러-파일-검토) · [OpenAPI](review-api/src/main/resources/static/openapi.yaml) |
| 파일의 토큰·복잡도 확인 또는 두 코드의 유사도 비교 | [기존 코어 API와 CLI](#명령줄과-docker) · 기본 포트 `8080` · DB 불필요 |
| GitHub PR 자동 검토 | [저장소별 Action](docs/pr-review-action.md) · [여러 저장소용 App](docs/github-app.md) |
| 규칙이나 모델 변경 전후 비교 | [정확도 보고서](docs/evaluation.md) · [평가 실행과 기준선 관리](tools/evaluation/README.md) |
| 서버 배포와 장애 대응 | [운영 안내서](docs/operations.md) · [운영 Compose](compose.prod.yml) · [배포 전 검증](local-review-guide.md#운영-배포-전-검증) |

두 서버는 독립적으로 실행됩니다. 웹 리뷰와 기록만 사용한다면 `8081` 서비스만 시작하면 됩니다. [설계 문서](docs/review-api-design.md)에서 단계별 구현 내용과 설계 결정을 확인할 수 있습니다.

## 폴더 구성

| 폴더 | 역할 | Git 포함 여부 |
| --- | --- | --- |
| `src/main/java/` | 어휘·구문 분석기, 지표·보안 규칙, CLI와 HTTP API의 Java 구현 | 포함 |
| `src/test/java/`, `src/test/resources/` | JUnit 테스트, Decaf 샘플, SARIF 2.1.0 검증 스키마 | 포함 |
| `review-api/` | Java 17 리뷰 서비스, PostgreSQL 스키마, OpenAPI 명세, 통합 테스트 | 포함 |
| `docs/` | API 설계, GitHub 연동, 평가 보고서, 운영 및 장애 대응 안내 | 포함 |
| `.github/` | PR 자동 리뷰, 정확도 회귀 검사, 운영 검증 워크플로 및 Dependabot 설정 | 포함 |
| `tools/` | 로컬 실행, PR 리뷰, 정확도 평가, 운영 Compose 검증 및 실험 스크립트 | 포함 (`__pycache__/` 제외) |
| `data/evaluation/` | 규칙 평가에 쓰는 공개 데이터 ZIP. 전체 평가 시 다운로드하고 해시 확인 | 제외 |
| `data/origin/` | 출처 라벨을 적은 매니페스트, 가져온 코드 샘플, 특징 CSV와 평가 보고서 등 로컬 실험 데이터 | 제외 |
| `target/`, `review-api/target/` | 각 모듈의 클래스, JAR, 테스트 보고서와 로컬 평가 결과 | 제외 |
| `.vscode/` | 에디터 실행 설정 | 포함 (코드 실행에는 필수 아님) |

빌드 결과는 Maven 또는 Docker 빌드 시 생성합니다. 리뷰 이력과 모델은 별도 Docker 볼륨에 보관합니다. [DB 조회와 보관](local-review-guide.md#db-조회와-보관)에서 위치를 확인하세요.

## 코어 기능과 지원 언어

| 기능 | 내용 |
|---|---|
| **토큰 분리** | 직접 구현한 렉서입니다. Python의 `INDENT`/`DEDENT`, f-string(PEP 701), Java 텍스트 블록, JavaScript 문자열·정규식·JSX 마크업을 처리합니다. |
| **구문분석** | Java·Python 재귀 하강 파서가 공통 형태의 AST를 만듭니다. 오류가 있어도 다음 문장부터 분석을 계속합니다. |
| **난이도 측정** | 순환 복잡도, Halstead, 중첩 깊이, 줄 수를 계산해 `EASY`~`VERY_HARD` 등급을 매깁니다. |
| **품질 규칙** | 14개. 빈 catch, 도달할 수 없는 코드, 가변 기본 인자, 쓰지 않는 import, 미구현 placeholder, 중복 코드 등. |
| **보안 규칙** | 15개, CWE 번호 포함. SQL·명령어·코드 주입, 하드코딩된 비밀값, 안전하지 않은 역직렬화, 취약한 해시와 암호, TLS 검증 끄기, XXE 등. |
| **클론 탐지** | 토큰을 정규화해 복사 코드(Type-1/2)를 찾고, 두 소스의 유사도를 계산합니다. |
| **스타일 지표** | Java·Python의 문서화 비율, 타입 힌트 비율, 이름 규칙 일관성. ⚠️ 작성자(사람/AI)를 판정하는 기능이 **아닙니다**. |

코어 라이브러리와 CLI는 런타임 의존성이 없고 Java 8 이상에서 동작합니다. 별도 리뷰 서비스는 Java 17과 PostgreSQL을 사용합니다.

| 언어 | 확장자 | 토큰·지표·클론 | 구문·품질·보안 규칙 |
| --- | --- | --- | --- |
| Java, Python | `.java`, `.py`, `.pyw` | 지원 | 지원 |
| JavaScript | `.js`, `.mjs`, `.cjs` | 지원 | 미지원 |
| React JSX | `.jsx` | 지원 | 미지원 |
| TypeScript | `.ts`, `.mts`, `.cts` | 지원 | 미지원 |
| React TSX | `.tsx` | 지원 | 미지원 |
| XML | `.xml` | 지원 | 미지원 |
| Decaf | `.decaf`, `.frag` | 지원 | 미지원 |

코어 API에서 `language: "react"`는 JSX로 처리하고 TypeScript React 파일은 `language: "tsx"` 또는 `.tsx` 파일 이름을 사용하세요. `/languages`의 `syntaxAndRules`와 `/analyze`의 `rulesApplied`로 규칙 검사 적용 여부를 확인할 수 있습니다. JavaScript 계열의 함수·복잡도 지표는 토큰에 기반한 근사치이며, 템플릿 문자열 안의 `${...}`는 하나의 문자열 토큰으로 셉니다. 리뷰 API에서 Java·Python 외의 파일은 `rulesApplied=false`로 표시됩니다.

## 검증 결과

[코드 리뷰 정확도 보고서](docs/evaluation.md)는 공개 정답 표본 2,553건과 자체 회귀 예제 58건을 분리합니다. 아래 수치는 [초기 기준선](tools/evaluation/baseline.json)에서 확인한 사례입니다.

| 평가 | 결과 | 검토할 점 |
|---|---|---|
| OWASP Java SQL 조립 검사 | 결함 272건 중 261건 검출, 정상 232건 중 227건 오탐 | 재현율이 96.0%여도 정상 코드에 지적이 자주 발생합니다. 실제 입력 경로를 확인하세요. |
| 로컬 AI `qwen2.5-coder:1.5b` | 두 프롬프트 모두 결함 6건 중 5건 검출, 수정한 6건 모두 지적 | 표본이 작고 오탐이 많습니다. AI 의견은 기본적으로 병합 실패 기준에서 제외합니다. |
| 비교용 `qwen2.5-coder:0.5b` | 두 프롬프트 모두 결함 6건 중 0건 검출 | 지적이 없다는 사실만으로 문제가 해결됐다고 판단할 수 없습니다. |

[평가 워크플로](.github/workflows/evaluation.yml)는 규칙별 정탐 감소와 오탐 증가를 검사합니다. AI 평가 설정에 변화가 없으면 저장된 실측값을 재사용합니다. 주간·수동 실행과 AI 평가 설정 변경 시에는 모델을 다시 실행합니다. [재현 방법과 판정 기준](tools/evaluation/README.md)을 참고하세요.

### 기존 렉서·파서 성능

아래는 이전 렉서·파서 성능 측정입니다. 정확도 보고서와 소스 버전 및 수집 범위가 다릅니다.

| 대상 | 규모 | 렉서 오류 | 파서 오류 | 크래시 | 분석 속도 |
|---|---|---|---|---|---|
| JDK 17 소스 전체 | 14,215개 파일, 470만 줄 | 0 | 0 | 0 | 약 28만 줄/초 |
| CPython 3.14 표준 라이브러리 | 3,602개 파일, 99만 줄 | 1 (CPython이 일부러 넣은 잘못된 코드) | 0 | 0 | 약 16만 줄/초 |

JDK와 CPython에는 지적마다 정답 라벨이 없어 지적 수의 변화를 추적합니다. 실제 오탐 여부는 사람이 확인해야 합니다.

## 설치 (JitPack)

```xml
<repositories>
    <repository><id>jitpack.io</id><url>https://jitpack.io</url></repository>
</repositories>
<dependency>
    <groupId>com.github.kkami121</groupId>
    <artifactId>Compiler_in_Java</artifactId>
    <version>0.2.0</version>
</dependency>
```

```groovy
repositories { maven { url 'https://jitpack.io' } }
dependencies { implementation 'com.github.kkami121:Compiler_in_Java:0.2.0' }
```

## 라이브러리 사용법

```java
// 종합 분석: 지표 + 품질/보안 발견 사항 + 스타일
AnalysisReport report = CodeAnalyzer.analyze(SourceFile.read(Paths.get("app.py")));
for (Finding f : report.findings()) {
    System.out.println(f.line() + " " + f.severity() + " " + f.ruleId() + " " + f.cwe() + " " + f.message());
}
report.highestSeverity();          // CI 게이트에 쓸 수 있다
report.metrics().difficulty();     // EASY ~ VERY_HARD

// 개별 기능
SyntaxTree tree  = CodeAnalyzer.parse(source, Language.JAVA);       // AST
LexResult tokens = CodeAnalyzer.tokenize(source, Language.PYTHON);
CodeMetrics m    = CodeAnalyzer.measure(source, Language.PYTHON);
List<ClonePair> clones = CodeAnalyzer.findClones(Arrays.asList(a, b));
double similarity      = CodeAnalyzer.similarity(a, b);              // 0.0 ~ 1.0
```

## 명령줄과 Docker

호스트에 설치된 Java 버전과 상관없이 Docker로 빌드하고 실행할 수 있습니다. 이미지를 빌드할 때 테스트도 함께 실행됩니다.

```bash
docker build -t code-analyzer:0.2.0 .

# 파일 분석 (읽기 전용 마운트, 네트워크 없음). HIGH 이상이 있으면 종료 코드 1
docker run --rm --network none -v "$PWD:/work:ro" code-analyzer:0.2.0 analyze app.py --fail-on high
docker run --rm -v "$PWD:/work:ro" code-analyzer:0.2.0 analyze src/Main.java --format json

# REST API (로컬에서만 열기)
docker run --rm -p 127.0.0.1:8080:8080 code-analyzer:0.2.0
# 또는
docker compose up -d api
docker compose run --rm cli analyze app.py
```

Java가 설치돼 있다면 jar로 바로 실행해도 됩니다: `java -jar code-analyzer-0.2.0.jar analyze app.py`

| 명령 | 설명 |
|---|---|
| `analyze <file>... [--format text\|json\|sarif] [--diff patch] [--config file] [--fail-on low\|medium\|high\|critical]` | 종합 분석 또는 변경 줄 검토 |
| `rules [--format text\|json]` | 29개 규칙의 설명과 수정 방법을 조회합니다. JSON에는 개선 전후 예시도 들어 있습니다. |
| `metrics <file>` | 지표와 난이도 |
| `tokens <file> [--format text\|json\|decaf]` | 토큰 (`decaf`는 컴파일러 과제 PA1 출력 형식) |
| `clones <file>... [--min-tokens N]` / `similarity <a> <b>` | 클론과 유사도 |
| `serve [--port 8080] [--host 127.0.0.1]` | REST API 서버 |

**REST API**: `POST /analyze`, `/metrics`, `/tokenize`는 `{"language": "python", "code": "..."}` 또는 `{"name": "App.tsx", "code": "const App = () => <h1>Hello</h1>;"}` 형식을 받습니다. `POST /clones`는 `{"files": [...], "minTokens": 30}`, `POST /similarity`는 `{"first": {...}, "second": {...}}`를 받습니다. `GET /health`와 `/languages`도 있습니다. 요청 본문은 1 MiB까지 받습니다. 인증과 요청 수 제한이 없으니 인터넷에 그대로 공개하지 마세요.

## 리뷰 API 실행과 호출

**[Windows 로컬 사용·관리 안내서](local-review-guide.md)**에서 Docker 실행과 종료, 웹 리뷰, PostgreSQL 연결과 백업, API 호출 예제, 오류별 해결 방법을 확인할 수 있습니다.

**[운영 배포 및 장애 대응 안내서](docs/operations.md)**에서 [운영 Compose](compose.prod.yml), 필수 환경 변수, 전용 키로 조회하는 `GET /v1/metrics`, 데이터 보존과 장애 복구 순서를 확인할 수 있습니다. 배포 전에는 `python tools/check-production.py`로 별도 임시 환경에서 검증합니다.

여러 파일을 검토하려면 별도 서비스인 `review-api`를 실행합니다. 기존 `serve`와 `/analyze`는 그대로 사용합니다. 두 서버는 독립적으로 동작합니다.

[OpenAPI 3.1 명세](review-api/src/main/resources/static/openapi.yaml)는 서비스 실행 후 `http://127.0.0.1:8081/openapi.yaml`에서도 확인할 수 있습니다.

### Windows에서 로컬 AI 리뷰 시작

Docker Desktop을 Linux 컨테이너 모드로 실행하고 저장소 루트에서 PowerShell로 다음 두 명령을 실행합니다. 호스트에 JDK, Maven, PostgreSQL, Ollama를 따로 설치할 필요가 없습니다. 첫 실행은 이미지, 빌드 의존성, 모델 다운로드를 위해 인터넷 연결과 여유 디스크 공간이 필요합니다.

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\tools\review-local.ps1 Start
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\tools\review-local.ps1 Test
```

- `Start`는 [기본 Compose](compose.review.yml)에 [로컬 설정](compose.local.yml)을 적용해 리뷰 API, PostgreSQL, Ollama를 시작합니다. CPU에서 실행하는 [qwen2.5-coder:1.5b](https://ollama.com/library/qwen2.5-coder:1.5b)를 처음 한 번 내려받습니다. GPU는 필요하지 않습니다. 코드 변경 후에는 `Start`로 다시 빌드합니다.
- [코드 리뷰 화면](http://127.0.0.1:8081/)과 API를 같은 서버에서 제공합니다. [상태 확인](http://127.0.0.1:8081/v1/health)과 [OpenAPI 명세](http://127.0.0.1:8081/openapi.yaml)도 브라우저로 열 수 있습니다. 로컬 설정은 Ollama 클라우드 기능, 외부 LLM, Webhook을 끕니다.
- `Test`는 빈 목록 처리가 빠진 평균 계산 함수를 제출하고 결과를 조회합니다. `status=completed`와 `llm.status=completed`를 확인합니다. 모델에 따라 지적이 없거나 분류가 다를 수 있습니다. 재실행 시 `llm.cacheHits`로 캐시 사용 여부를 확인합니다.
- `Status`로 컨테이너 상태를 봅니다. `Stop`은 컨테이너를 내리고 DB와 모델 볼륨은 유지합니다. 최초 생성한 키와 암호는 사용자 폴더의 `%LOCALAPPDATA%\CodeAnalyzerReview\local.env`에 평문으로 저장되므로 파일을 공유하지 마세요. 기존 볼륨 사용 중에는 삭제하거나 재발급하지 마세요.

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\tools\review-local.ps1 Status
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\tools\review-local.ps1 Stop
```

### 브라우저에서 코드 리뷰하기

1. `Start` 후 [http://127.0.0.1:8081/](http://127.0.0.1:8081/)을 엽니다. 첫 화면에는 서버가 고정된 Python 예제를 실제 규칙으로 분석한 결과가 표시됩니다. 키가 필요 없고 기록에 남지 않습니다.
2. 아래 명령을 저장소 루트에서 실행합니다. 화면 오른쪽 위 **API 키**에 붙여넣고 **연결하기**를 누른 다음 클립보드를 비우세요. 화면은 키와 소스를 브라우저 저장소에 저장하지 않습니다. 새로고침하면 다시 연결해야 합니다.

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\tools\review-local.ps1 CopyKey
```

3. **파일 열기**로 UTF-8 Java 또는 Python 파일 하나를 선택합니다. 또는 **+**로 편집기를 비우고 언어를 선택한 뒤 코드를 붙여넣습니다. 기본 제한은 파일당 1 MiB입니다.
4. **리뷰 실행**을 누릅니다. 기본은 전체 파일 규칙 검사입니다. **로컬 AI**를 켜면 파일 전체를 신규 변경분으로 처리해 분석 가능한 범위를 로컬 모델로 보냅니다. 민감한 값은 제출 전에 제거하세요. 웹 화면에서는 클라우드 모델을 호출하지 않습니다.
5. 결과에서 심각도와 유형으로 필터링하고 항목을 눌러 해당 줄과 수정 제안을 확인합니다. AI 의견은 사람이 확인해야 하며 기본 통과 조건에는 규칙만 반영됩니다. **내보내기**로 전체 결과 JSON이나 규칙 결과 SARIF를 받습니다. 예제는 JSON만 제공합니다.
6. **리뷰 기록**에서 같은 키로 제출한 보관 기간 내 최근 50건을 봅니다. 키를 공유하면 기록도 공유됩니다. 과거 결과에는 파일명과 줄 번호가 표시되고 원본 편집기는 복원되지 않습니다. **검사 규칙**에서 이름이나 CWE 번호로 규칙을 찾을 수 있습니다.

웹 리소스는 [static](review-api/src/main/resources/static)에 있으며 별도 프런트엔드 서버가 필요 없습니다. 글꼴은 [Pretendard](https://github.com/orioncactus/pretendard)의 [SIL Open Font License](review-api/src/main/resources/static/fonts/LICENSE.txt)에 따라 함께 제공합니다.

### PowerShell로 Git 변경분 검토하기

Git이 추적하는 UTF-8 Java 또는 Python 파일을 수정한 뒤 아래 경로를 실제 파일 경로로 바꿉니다. 다른 Git 저장소의 파일도 절대 경로로 지정할 수 있습니다.

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\tools\review-local.ps1 Review -Path .\app.py
```

스크립트는 해당 파일의 저장소를 찾아 HEAD와 현재 파일의 차이(스테이징 포함)를 구합니다. 변경 후 파일 전체와 patch는 로컬 API로 전달하고, 모델에는 마스킹한 변경 범위와 주변 문맥을 전달합니다. 커밋이나 푸시는 하지 않습니다. 새 파일은 먼저 Git이 추적하는 상태여야 합니다. 삭제만 있는 변경은 새 줄이 없어 AI 검토 대상에서 제외됩니다.

다른 클라이언트에서 테스트할 때는 로컬 설정의 `LOCAL_CLIENT_KEY`를 `X-API-Key` 헤더에 사용합니다. PowerShell에서 키를 화면에 출력하지 않고 규칙 목록을 가져올 수 있습니다.

```powershell
$local = Get-Content -Raw "$env:LOCALAPPDATA\CodeAnalyzerReview\local.env" | ConvertFrom-StringData
$headers = @{'X-API-Key' = $local.LOCAL_CLIENT_KEY}
Invoke-RestMethod 'http://127.0.0.1:8081/v1/rules' -Headers $headers
```

### 기본 Docker Compose로 규칙 검사만 시작

위의 Windows 환경을 실행했다면 이 절은 건너뜁니다. 기본 구성에는 모델 서버가 없습니다. 두 구성을 동시에 같은 포트에 실행할 수 없습니다.

저장소 루트에서 Bash와 OpenSSL로 최초 설정을 만듭니다. 아래 예시는 같은 셸에서 실행하세요. 기존 DB 볼륨이 있으면 처음 설정한 DB 암호와 큐 암호화 키를 사용합니다. 새 키를 매번 생성하면 기존 DB에 접속하거나 대기 중인 작업을 복호화할 수 없습니다.

```bash
export REVIEW_DB_PASSWORD="$(openssl rand -hex 32)"
export REVIEW_QUEUE_KEY="$(openssl rand -hex 32)"
API_KEY="$(openssl rand -hex 32)"
export REVIEW_KEY_HASHES="$(printf '%s' "$API_KEY" | openssl dgst -sha256 -r | cut -d' ' -f1)"
docker compose -f compose.review.yml up -d --build
curl -sS http://127.0.0.1:8081/v1/health
```

원본 API 키는 호출자에게만 보관하고 서비스에는 SHA-256 해시를 소문자 16진수로 전달합니다. 여러 키의 해시는 쉼표로 구분합니다. 비밀값은 저장소에 커밋하지 마세요. Compose는 서비스 포트를 루프백에만 공개하고 DB를 별도 볼륨에 보관합니다. 중지할 때는 `docker compose -f compose.review.yml down`을 사용합니다.

### 여러 파일 검토

```bash
API=http://127.0.0.1:8081/v1
curl -sS -H "X-API-Key: $API_KEY" "$API/rules"
curl -sS -H "X-API-Key: $API_KEY" -H 'Content-Type: application/json' \
  "$API/reviews" --data-binary @- <<'JSON'
{
  "repository": "example/demo",
  "files": [
    {
      "path": "app.py",
      "content": "eval(value)\n",
      "patch": "@@ -1 +1 @@\n-print(value)\n+eval(value)\n"
    },
    {
      "path": "Main.java",
      "content": "class Main {}\n",
      "patch": "@@ -0,0 +1 @@\n+class Main {}\n"
    }
  ],
  "options": {"scope": "changed", "llm": "off", "failOn": "high"}
}
JSON
```

작은 규칙 검사 요청은 HTTP 200과 결과를 반환합니다. LLM을 요청했거나 파일이 5개를 넘거나 본문이 128 KiB를 넘거나 실행 슬롯이 모두 사용 중이면 HTTP 202와 `{"id":"…","status":"queued"}`를 반환합니다. 응답의 `id`를 사용해 최초 요청과 같은 키로 조회합니다.

```bash
ID='<응답의 id>'
curl -sS -H "X-API-Key: $API_KEY" "$API/reviews/$ID"
curl -sS -H "X-API-Key: $API_KEY" "$API/reviews/$ID/sarif" -o review.sarif
```

- 상태는 `queued`, `running`, `completed`, `failed`, `timed_out`입니다. 완료된 작업만 SARIF를 제공합니다. 실패 사유는 `error`로 반환합니다.
- `content`에는 변경 후 파일 전체를 넣습니다. 기본 범위는 `full`입니다. `changed`에서는 파일별 unified diff 또는 `@@`로 시작하는 hunk를 추가합니다. 경로는 저장소 기준으로 `/`를 사용합니다. `repository`, `base`, `head`는 선택적 메타데이터이며 서버가 저장소에서 코드를 가져오지 않습니다.
- Java·Python 외의 파일과 변경 모드에서 patch가 없는 파일은 `rulesApplied=false`와 사유를 남깁니다. `summary.passed`는 검사된 파일의 심각도 기준 충족 여부이고 `summary.complete`는 미지원·누락·파싱 오류 없이 검사가 끝났는지 나타냅니다. **자동화에서는 두 값이 모두 true인지 확인하세요.** 검사한 파일이 없으면 두 값 모두 false입니다.
- `options.config`에는 아래 CLI 설정과 같은 JSON 객체를 넣습니다. `options.failOn`이 우선하며 둘 다 생략하면 `high`입니다.
- 인증 실패는 401, 다른 키의 작업이나 만료된 작업은 404, SARIF 미준비는 409, 잘못된 입력은 400, 크기·파일 수 초과는 413, 키별 요청 한도 초과는 429, 동기 분석 시간 초과는 504입니다.
- 동시에 제출할 수 있는 HTTP 요청은 인스턴스당 4개입니다. 초과하면 503 `SUBMISSION_BUSY`를 반환합니다. JSON 구조가 지나치게 복잡하거나 Java·Python의 괄호와 들여쓰기 중첩이 128단계를 넘으면 413을 반환합니다. 비동기 분석 중 중첩 제한에 걸리면 작업 상태가 `failed`, 오류가 `SOURCE_TOO_DEEP`이 됩니다.

### 선택적 AI 리뷰

`options.llm`은 기본 `off`입니다. `local`은 운영자가 지정한 Ollama 호환 서버, `cloud`는 허용된 키로 OpenAI Chat Completions를 사용합니다. 모드 간 자동 전환은 없습니다. 미허용 클라우드 요청은 403, 선택한 모델이 설정되지 않은 경우는 422입니다.

규칙 분석 후에만 AI 리뷰가 실행됩니다. `scope=full`이어도 모델에는 patch에 표시된 추가·수정 줄과 제한된 주변 문맥만 보냅니다. 따라서 **AI 리뷰에는 파일별 patch가 필요합니다.** 모델 입력에는 경로·언어와 기존 규칙 ID·줄·심각도도 들어갑니다. 원본 diff와 삭제된 줄은 보내지 않습니다. 코어 비밀값 규칙과 키 패턴으로 민감한 줄을 치환합니다. 마스킹이 모든 비밀값 제거를 보장하지 않으므로 외부 전송 제한이 있는 코드는 로컬 모드만 사용하세요.

- `findings[].source`는 `rule`과 `llm`을 구분합니다. LLM 응답은 스키마, 경로, 변경 줄 범위와 신뢰도를 검증합니다. 겹치는 위치에서 CWE 또는 메시지가 일치하는 지적은 규칙을 우선합니다. AI의 열 정보는 null이며 `confidence`는 모델이 보고한 값입니다. 실제 정확도를 의미하지 않습니다.
- `summary.severityCounts`와 SARIF는 규칙 전용입니다. AI 제안은 `summary.llmSeverityCounts`에 따로 집계하고 기본적으로 통과 여부에 영향을 주지 않습니다. 사람이 검토한 뒤 수정하세요.
- `llm.status`는 `completed`, `partial`, `skipped` 중 하나입니다. `llm.reason`에서 변경 범위 누락, 호출·예산 제한, 응답 오류 등을 확인하세요. 형식 오류는 한 번 재시도합니다. AI 장애가 발생해도 규칙 결과를 반환합니다. `llm.masked`, `calls`, `cacheHits`, `inputTokens`, `outputTokens`, `costMicrosUsd`도 제공합니다.
- 로컬 예시에서 `PROVIDER_UNAVAILABLE`이면 `Status`와 `docker exec code-review-local-ollama-1 ollama list`로 모델을 확인하세요. `NO_REVIEWABLE_CHANGES`이면 지원 언어와 patch를 확인합니다. `INVALID_RESPONSE`이면 두 번 모두 응답 형식을 검증하지 못한 상태입니다.

| 환경 변수 | 기본값과 역할 |
|---|---|
| `REVIEW_LLM_LOCAL_URL` / `REVIEW_LLM_LOCAL_MODEL` | 기본 서버 주소는 비어 있습니다. 로컬 Compose가 내부 `/v1/chat/completions` 주소와 모델을 지정합니다. |
| `REVIEW_LLM_CONTEXT_LINES` / `REVIEW_LLM_CONFIDENCE` | 앞뒤 3줄, 신뢰도 하한 0.7 |
| `REVIEW_LLM_MAX_TOKENS` / `REVIEW_LLM_MAX_CALLS` | 호출당 4,096 토큰 추정 상한에 출력 512개를 포함합니다. 검토당 최대 6회, 보안 관련 변경부터 처리합니다. |
| `REVIEW_LLM_TIMEOUT_SECONDS` / `REVIEW_LLM_CACHE_MINUTES` | 모델 처리 시간 120초, 프로세스 내 캐시 30분. 0분이면 캐시를 끕니다. 키·저장소·모델·프롬프트·입력별로 구분합니다. |
| `REVIEW_LLM_BLOCK` | 기본 false. true일 때만 신뢰도 기준을 통과한 AI 지적에도 `failOn`을 적용합니다. |
| `REVIEW_LLM_MONTHLY_TOKENS` / `REVIEW_LLM_MONTHLY_MICROS` | API 키별 UTC 월 한도 1,000,000 토큰과 0 마이크로달러입니다. 로컬 비용은 0으로 기록합니다. |

클라우드 사용은 기본 구성에서만 별도로 활성화합니다. 서버 비밀값 `REVIEW_LLM_CLOUD_TOKEN`, [구조화 출력](https://developers.openai.com/api/docs/guides/structured-outputs)을 지원하는 모델명 `REVIEW_LLM_CLOUD_MODEL`, 허용할 호출자 키 해시 목록 `REVIEW_LLM_CLOUD_KEYS`를 설정합니다. `REVIEW_LLM_INPUT_MICROS`와 `REVIEW_LLM_OUTPUT_MICROS`에는 각각 1,000토큰당 가격을 마이크로달러 정수로 넣고 월 비용 한도를 설정하세요. 1달러는 1,000,000마이크로달러입니다. 호출 전 UTF-8 바이트 기반 추정량을 예약하고 응답의 사용량으로 정산합니다. 사용량을 받지 못하면 예약량을 유지하고 `estimatedUsage=true`를 표시합니다. 실제 청구액은 제공사에서 확인하세요.

### 제한과 보존 정책

| 환경 변수 | 기본값 | 적용 범위 |
|---|---|---|
| `REVIEW_REQUESTS_PER_MINUTE` | 120 | API 키별 고정 1분 구간의 요청 수. 상태 확인과 고정 예제는 제외 |
| `REVIEW_MAX_FILES` / `REVIEW_MAX_FILE_BYTES` | 50 / 1048576 | 요청당 파일 수와 파일별 UTF-8 바이트 |
| `REVIEW_MAX_BODY_BYTES` | 4194304 | patch와 JSON을 포함한 전체 본문 |
| `REVIEW_SYNC_FILES` / `REVIEW_SYNC_BYTES` | 5 / 131072 | 즉시 실행 기준 |
| `REVIEW_TIMEOUT_MS` / `REVIEW_WORKERS` | 15000 / 2 | 분석 JVM 실행 시간과 서비스 인스턴스당 동시 분석 수 |
| `REVIEW_QUEUE_TTL_SECONDS` | 300 | 비동기 입력의 최대 보존 시간 |
| `REVIEW_DELETE_ON_CLAIM` | 기본 false, 운영 true | 워커 인수 시 원본 암호문 삭제. 삭제한 작업은 자동 재시도 불가 |
| `REVIEW_METRICS_KEY_HASH` | 미설정, 운영 필수 | 리뷰 키와 별도로 발급한 지표 조회용 키의 SHA-256 해시 |
| `REVIEW_RETENTION_HOURS` | 168 | 완료·실패 결과 및 SARIF의 보존 시간 |

동기 요청은 원문을 DB에 넣지 않습니다. 비동기 입력은 AES-GCM으로 암호화해 PostgreSQL에 임시 저장합니다. 운영 기본값에서는 워커가 인수할 때 원본을 지웁니다. 기본 Compose에서는 AI 호출 직전 또는 완료·실패·만료 시 지웁니다. 결과에는 파일 경로, 위치, 규칙 설명, 수정 가이드, fingerprint가 포함됩니다. DB 백업과 WAL에는 암호화된 데이터가 남을 수 있습니다. 키 해시별 분당 요청 건수는 30일간 보관합니다.

선택적으로 `REVIEW_WEBHOOK_URL`과 32자 이상의 `REVIEW_WEBHOOK_SECRET`을 함께 설정하면 모든 작업의 종료 상태를 운영자가 지정한 HTTPS 주소에 POST합니다. 요청 본문에는 `id`, `status`, `timestamp`(Unix 초)만 포함됩니다. 수신자는 원본 바이트로 HMAC-SHA256을 계산해 `X-Review-Signature`의 `sha256=<hex>` 값과 비교하고 시각과 작업 ID로 재전송을 확인하세요. 응답이 2xx가 아니면 15초 간격으로 최대 두 번 더 시도합니다.

### 서비스 개발과 테스트

JDK 17, Maven, Docker를 준비하고 저장소 루트에서 실행합니다. 서비스 테스트는 Testcontainers로 임시 PostgreSQL을 시작합니다.

```bash
mvn install
mvn -f review-api/pom.xml verify
```

직접 실행할 때는 위의 키 설정과 `REVIEW_DB_URL`(JDBC URL), `REVIEW_DB_USER`, `REVIEW_DB_PASSWORD`를 지정한 뒤 `java -jar review-api/target/review-api.jar`를 실행합니다. 서비스 전용 DB에서 최초 실행 시 테이블과 인덱스를 생성합니다.

### 운영 검증

[운영 구성](compose.prod.yml)은 API와 워커를 비루트 계정과 읽기 전용 파일 시스템에서 실행합니다. CPU 2개 분량과 메모리 2 GiB를 공유합니다. 운영 서버에서는 `GET /v1/health`로 DB 연결을 확인하고, 전용 키로 [운영 지표](local-review-guide.md#운영-지표-조회)를 조회합니다. HTTP 요청 성공률과 비동기 리뷰 작업 성공률을 따로 확인하세요.

[운영 CI](.github/workflows/operations.yml)는 API 통합 테스트와 격리된 Docker 검증을 실행합니다. PR에서는 새로 추가되는 의존성의 심각도 high 이상 취약점을 검사합니다. [Dependabot](.github/dependabot.yml)은 Maven, Docker, GitHub Actions 업데이트를 매주 확인합니다. 실제 서버 배포와 GitHub App 설치는 별도 작업입니다.

## GitHub PR 자동 리뷰

[GitHub Actions 사용 가이드](docs/pr-review-action.md)와 [적용 워크플로](.github/workflows/code-review.yml)를 참고하세요. 기본 모드는 러너에서 Docker로 Java·Python 변경 줄을 검사합니다. 별도 서버와 리뷰 API 키가 필요 없습니다. API 모드는 기존 리뷰 서비스에서 규칙 결과와 로컬 AI 의견을 받습니다.

같은 저장소의 PR에는 줄 댓글과 요약을 게시하고 규칙 SARIF를 Code Scanning에 업로드합니다. 기본 실패 기준은 HIGH 이상입니다. 포크와 Dependabot PR은 로컬 검사 후 실행 요약과 결과 파일만 남깁니다.

## GitHub App으로 여러 저장소 검토하기

[설치 가이드](docs/github-app.md) · [코드·개인정보 처리 방침](docs/github-app-privacy.md)

`review-api`의 선택 기능입니다. 설치한 저장소의 PR 변경 줄을 분석하고 GitHub Check Run에 요약과 파일 주석을, PR에 줄 댓글을 남깁니다. 기본값은 App 비활성화와 AI 전송 끄기입니다. GitHub App 등록과 웹훅을 받을 HTTPS 주소가 필요합니다. 같은 저장소에서 Action과 App을 함께 사용하면 검토가 중복될 수 있습니다.

## 변경 줄 리뷰와 SARIF

이 기능은 현재 소스에서 `mvn package`로 빌드한 JAR에 포함됩니다. 저장소 루트에서 실행하고 분석할 파일은 변경 후 버전으로 준비합니다.

```bash
java -jar target/code-analyzer-0.2.0.jar rules --format json
git diff --no-color --no-ext-diff --output=target/review.patch HEAD -- src/Main.java app.py
java -jar target/code-analyzer-0.2.0.jar analyze src/Main.java app.py --diff target/review.patch --format sarif --fail-on high > target/review.sarif
```

위 예시는 HEAD와 작업 트리 사이의 변경을 검토합니다. PR에서는 해당 PR의 head를 체크아웃한 뒤 `HEAD` 대신 `origin/main...HEAD`처럼 기준 브랜치와의 공통 조상부터 비교합니다. Windows PowerShell 5.1에서 리디렉션으로 인한 인코딩 변환을 피하려면 마지막 줄을 명령 프롬프트에서 실행합니다.

- `--diff`는 패치에서 파일을 열지 않습니다. 명시한 파일 중 추가·수정 줄이 있는 파일을 **전체 분석**하고, 그 줄과 범위가 겹치는 발견만 보고합니다. 삭제 전용 변경과 미변경 파일은 건너뜁니다. 새 경로 기준으로 비교하므로 실행 위치와 경로가 맞아야 합니다.
- `---`, `+++`, `@@` 헤더를 포함한 Git unified diff를 사용합니다. 빈 diff는 빈 결과입니다. hunk 줄 수가 맞지 않으면 종료 코드 2로 거절합니다. 패치가 실제 소스와 같은 커밋에서 생성됐는지는 호출자가 확인해야 합니다.
- 지표와 구문 오류는 파일 전체 기준입니다. 규칙을 지원하지 않는 언어는 JSON에서 `rulesApplied=false`입니다. SARIF 결과가 비어 있어도 검사 범위와 파싱 오류를 따로 확인합니다.
- JSON의 기존 `rule` 필드는 유지하며 `endLine`, `endColumn`, `fingerprint`, `remediation`을 추가했습니다. 줄·열은 1부터 시작하고 끝 문자를 포함합니다. fingerprint는 규칙 ID, 구분자를 통일한 파일 경로, 공백을 정규화한 시작 줄을 SHA-256으로 해시합니다. 줄 번호가 밀려도 유지되지만 파일명 변경 시 바뀌며 같은 문장이 반복되면 같을 수 있습니다.

#### 설정 파일

`analyze`는 실행 디렉터리의 `.codeanalyzer.json`을 자동으로 읽습니다. `--config 경로`를 지정하면 해당 파일만 사용합니다. 기존 JSON 파서를 재사용해 Java 8 코어에 런타임 의존성을 추가하지 않았습니다. PR 자동화에서는 신뢰할 수 있는 기준 브랜치의 설정을 명시하세요.

```json
{
  "rules": {
    "todo-comment": false,
    "unused-import": true,
    "sql-injection": "critical"
  },
  "exclude": ["**/generated/**", "vendor/**"],
  "failOn": "high"
}
```

- `false`는 해당 규칙의 보고를 끄며 `true` 또는 생략은 기존 문맥별 심각도를 유지합니다. 심각도 이름을 지정하면 그 값으로 덮어씁니다. 모르는 규칙 ID나 설정 키는 오류입니다.
- `exclude`는 저장소 상대 경로를 Java NIO glob으로 비교합니다. 앞의 `**/`는 루트도 포함합니다. 제외 파일은 CLI에서 읽지 않습니다.
- 명령행 `--fail-on`이 설정의 `failOn`보다 우선합니다. 설정과 diff를 적용한 뒤 기준 이상이면 종료 코드 1입니다. 둘 다 생략하면 발견 때문에 실패하지 않습니다. 기존 파일 읽기 오류도 종료 코드 1이므로 표준 오류를 함께 확인하세요.

#### Java 라이브러리

```java
import io.github.kkami121.codeanalyzer.CodeAnalyzer;
import io.github.kkami121.codeanalyzer.SourceFile;
import io.github.kkami121.codeanalyzer.analysis.*;
import io.github.kkami121.codeanalyzer.sarif.SarifWriter;

// configJson, patchText, content는 호출자가 준비한 문자열입니다.
AnalysisConfig config = AnalysisConfig.parse(configJson);
DiffParser diff = DiffParser.parse(patchText);
SourceFile file = new SourceFile("app.py", content);
if (!config.excludes(file.name())) {
    AnalysisReport review = CodeAnalyzer.analyze(file).filter(config, diff);
    String sarif = SarifWriter.write(review);
    for (Finding f : review.findings()) {
        System.out.println(f.ruleId() + " " + f.remediation());
    }
}
for (Rule rule : CodeAnalyzer.rules()) {
    System.out.println(rule.id() + " " + rule.goodExample());
}
```

라이브러리는 설정 파일을 자동으로 읽지 않습니다. 기본 설정은 `AnalysisConfig.DEFAULT`, 전체 검사는 `filter(config, null)`입니다. `diff.ranges(path)`는 새 파일의 시작 줄과 끝 줄을 양쪽 포함으로 반환합니다. 여러 파일은 `SarifWriter.write(reports)`에 `Iterable<AnalysisReport>`를 넘깁니다.

| 분석기 심각도 | SARIF level |
|---|---|
| INFO, LOW | `note` |
| MEDIUM | `warning` |
| HIGH, CRITICAL | `error` |

SARIF는 UTF-16 코드 단위로 열을 세고 끝 열은 마지막 문자 다음 위치입니다. 원래 심각도는 `properties.severity`에 보존하며 `runs[].properties.analyzedFiles`에 파일별 규칙 적용 여부와 어휘·구문 오류 수를 기록합니다. [OASIS SARIF 2.1.0 스키마](https://github.com/oasis-tcs/sarif-spec/blob/main/sarif-2.1/schema/sarif-schema-2.1.0.json)를 `src/test/resources/sarif-schema-2.1.0.json`에 두고 테스트에서 검증합니다.

## 작성 출처에 관한 별도 연구

아래 실험은 코드의 스타일 특징과 작성 출처의 관계를 살펴본 기록입니다. 웹 리뷰, PR 검사, 통과 여부에는 사용하지 않습니다. 코드 문제를 얼마나 잘 찾는지 보려면 [코드 리뷰 정확도 보고서](docs/evaluation.md)를 확인하세요.

### 실험 데이터 준비

어휘 분석 결과만으로 작성 주체를 확정할 수 없습니다. 사람에게 검토를 요청할 신호가 유용한지 확인하려면 출처가 확인된 코드를 먼저 모아야 합니다. `data/origin/manifest.csv`에 샘플별로 다음 값을 기록하세요.

`data/origin/`은 로컬 실험 데이터이므로 Git에 포함하지 않습니다. 아래 샘플 수와 수치는 이 작업 환경에서 수행한 실험 기록입니다. 새로 받은 저장소에서는 직접 매니페스트와 소스 파일을 준비해야 합니다.

현재 목록에는 Python 코드 300개가 들어 있습니다. [H-AIRosettaMP](https://huggingface.co/datasets/isThisYouLLM/H-AIRosettaMP) (MIT, Gurioli 외, SANER 2025)에서 Rosetta Code 출처 사람 코드 50개와 StarCoder2 생성 코드 50개를 같은 과제별로 짝지었습니다. [HumanVsAICode](https://huggingface.co/datasets/OSS-forge/HumanVsAICode) (CC BY-SA 4.0, Cotroneo 외, ISSRE 2025)에서 CodeSearchNet 출처 사람 코드 50개와 같은 함수에 대한 ChatGPT·DeepSeek·Qwen 생성 코드 각 50개를 추가했습니다. 각 출처에서 원본 과제 또는 함수 그룹의 절반을 학습, 절반을 시험에 배정했습니다. `provenance`에는 데이터셋 원본 행 번호와 생성 모델을 기록했습니다. 현재 어휘 분석기에서 오류 없이 읽히는 샘플만 선별했습니다. 이 데이터는 공개 연구 데이터의 특정 생성 방식에 한정되며 실제 제출 코드의 작성 주체를 대표하지 않습니다.

| 열 | 의미 |
| --- | --- |
| `path` | 목록 파일 기준 상대 경로의 UTF-8 소스 파일 |
| `label` | 작성 과정이 확인된 `human` 또는 `ai` |
| `language` | `java` 또는 `python` (처음에는 한 언어씩 평가 권장) |
| `group` | 같은 과제·원본·파생본을 묶는 식별자 |
| `split` | `train` 또는 `test`; 같은 그룹은 양쪽에 넣지 않음 |
| `provenance` | 라벨의 근거(작성 기록, 생성 도구·모델·설정 등) |

작성 이력을 확인할 수 있는 샘플만 사용하세요. AI 생성 샘플은 프롬프트와 모델을 기록하고, 사람 작성 샘플은 AI 도구 사용 여부를 확인하세요. 과제와 난이도가 비슷한 두 집단을 모으고, 생성 코드의 수정본과 동일 과제의 변형은 같은 `group`에 넣으세요. 제출 코드에 개인정보나 비밀값이 있으면 수집 전에 제거하세요.

서버를 실행한 다음 평가 스크립트를 사용합니다.

```text
mvn package
java -jar target/code-analyzer-0.2.0.jar serve --host 127.0.0.1 --port 8080
python tools/evaluate_origin.py data/origin/manifest.csv --features-out origin-features.csv
```

스크립트는 기존 `/tokenize`와 `/metrics` API에서 토큰 수, 식별자·리터럴 비율, 주석 비율, 코드 줄 수, 함수 수, 평균 복잡도, 최대 중첩 깊이를 뽑습니다. 어휘 오류가 있는 파일은 중단합니다. 학습 데이터의 두 집단 중심까지 거리를 비교하는 단순 기준 모델을 쓰며, 학습 데이터의 특징 중앙값과 허용 오탐률 0%, 5%, 10%, 20%에서 시험 데이터의 오탐률·AI 코드 재현율을 출력합니다. 기준값은 학습 데이터에서만 정합니다. 이는 **평가용 기준선**이며 결과를 AI 작성 확률이나 확정 판정으로 해석하면 안 됩니다.

현재 시험 데이터는 사람 코드 50개, AI 코드 100개입니다. 학습 허용 오탐률 0% 기준에서는 시험 오탐 1/50, AI 검출 1/100입니다. 학습 허용 오탐률 5% 기준에서는 시험 오탐 4/50, AI 검출 11/100입니다. 10% 기준에서는 8/50, 19/100이며 20% 기준에서는 12/50, 34/100입니다. 학습 기준과 시험 결과가 다를 수 있고, 어느 기준도 검토 요청에 바로 쓰기에는 놓치는 코드가 많습니다.

### 출처별 특징과 모델 비교

`python -m pip install scikit-learn` 후 `python tools/compare_origin_models.py data/origin/features.csv`를 실행하면 `data/origin/model-comparison.json`과 같은 비교 결과를 볼 수 있습니다. 훈련 과제에 대해 5분할 그룹 교차검증을 실시하고, 학습 허용 오탐률 10%에서 모델과 특징 집합을 선택한 뒤 보류 시험 과제로 한 번 평가했습니다. 비교 대상은 로지스틱 회귀·랜덤 포레스트와 전체·스타일·크기 특징 조합입니다.

선택된 **크기 특징(토큰 수, 코드 줄 수, 함수 수) + 로지스틱 회귀**는 그룹 교차검증에서 사람 오탐 5/50, AI 검출 40/100이었고, 보류 시험에서 사람 오탐 4/50, AI 검출 42/100이었습니다. 보류 시험의 출처별 결과는 Rosetta 사람 코드 오탐 3/25, CodeSearchNet 사람 코드 오탐 1/25, StarCoder2 검출 7/25, ChatGPT 12/25, DeepSeek 10/25, Qwen 13/25입니다.

학습 과제의 짝 비교에서 AI 코드의 토큰 수 중앙 차이는 Rosetta에서 사람 코드보다 **+16**, HumanVsAICode에서 **−19.3**입니다. 출처마다 방향이 달라 코드 길이가 안정적인 작성 주체 신호라고 볼 수 없습니다. 이 비교는 공개 데이터의 기준선 실험이며 실제 검토 요청 API에 넣을 모델로 확정하지 않았습니다.

### 공개 연구 데이터 확장 평가 (2026-12-01)

`tools/benchmark_public_origin.py`는 [HumanVsAICode](https://huggingface.co/datasets/OSS-forge/HumanVsAICode)에서 언어별 5,000개 과제를 무작위 추출하고, [H-AIRosettaMP](https://huggingface.co/datasets/isThisYouLLM/H-AIRosettaMP)의 Java·Python 과제는 모두 사용합니다. 같은 과제는 학습·시험에 나누지 않고, 반복 수록된 Rosetta 사람 코드는 중복 제거합니다. Rosetta 원본의 들여쓰기용 NBSP는 일반 공백으로 바꿔 분석합니다. 원본 데이터의 이용 조건은 각 데이터셋 페이지에서 확인하세요.

실험을 다시 하려면 `python -m pip install duckdb scikit-learn` 후 원본 파일을 `data/origin/public_cache/` 아래 다음 이름으로 저장하고 위의 API 서버를 실행하세요. 이번 실험의 데이터셋 리비전은 HumanVsAICode `03cac5dd2096c8901cb7a74e2ecbd26624ada497`, H-AIRosettaMP `050f4df73df163e6436a0b06014227e9d1d5d87f`입니다.

- `HumanVsAICode-java.jsonl` ← HumanVsAICode의 `java_dataset.jsonl`
- `HumanVsAICode-python.jsonl` ← HumanVsAICode의 `python_dataset.jsonl`
- `H-AIRosettaMP.parquet` ← H-AIRosettaMP의 `data/train-00000-of-00001.parquet`

```text
python tools/benchmark_public_origin.py --server http://127.0.0.1:8080 --oss-groups 5000 --workers 8
```

결과는 Git에서 제외한 `data/origin/expanded-benchmark/report.json`과 언어별 특징 CSV에 남습니다. 같은 과제끼리 분리한 보류 시험 결과는 다음과 같습니다. 모델은 각 언어의 학습 데이터에서 선택한 스타일 특징 + 로지스틱 회귀입니다.

| 언어 | 분석 시도 / 특징 추출 | 사람 코드 오탐 | AI 코드 검출 |
| --- | ---: | ---: | ---: |
| Java | 26,586 / 26,532 | 121 / 1,201 | 1,869 / 4,105 |
| Python | 27,563 / 27,330 | 106 / 1,191 | 800 / 4,148 |

출처별 차이가 큽니다. Rosetta 사람 코드 오탐은 Java 87/176, Python 60/197이었고, HumanVsAICode 사람 코드는 Java 34/1,025, Python 46/994였습니다. 이 공개 데이터 결과만으로 실제 제출 코드의 작성자를 판정하면 안 됩니다.

## 규칙

**보안** (규칙 이름 · CWE)

| 규칙 | CWE | 탐지 내용 |
|---|---|---|
| sql-injection | 89 | 연결이나 포맷팅으로 만든 문자열을 `execute`, `executeQuery` 등에 넘김. 함수 안의 변수 대입까지 추적 |
| command-injection | 78 | `os.system`, `shell=True`, `Runtime.exec`에 조립한 명령어를 넘김 |
| code-injection | 95 | `eval`/`exec`, `ScriptEngine.eval` |
| hardcoded-secret | 798 | 비밀값 이름에 문자열을 대입, AWS·GitHub·Slack·OpenAI 키 형식, URL 안의 비밀번호 |
| insecure-deserialization | 502 | pickle, marshal, `yaml.load`, `ObjectInputStream`, `XMLDecoder` |
| weak-hash / weak-cipher | 328 / 327 | MD5, SHA-1, DES, RC4, ECB 모드 |
| insecure-random | 330 | 토큰이나 비밀번호를 `random` 또는 `java.util.Random`으로 생성 |
| tls-verification-disabled | 295 | `verify=False`, `CERT_NONE`, 모든 인증서를 믿는 TrustManager/HostnameVerifier |
| xml-external-entities | 611 | 보안 설정 없는 XML 파서 팩토리 |
| debug-mode-enabled, insecure-temp-file, bind-all-interfaces, missing-timeout, stack-trace-exposure | 489, 377, 1327, 400, 209 | |

**품질**: empty-catch, broad-exception, long-function, high-complexity, deep-nesting, too-many-parameters, mutable-default-argument, unused-import, unreachable-code, placeholder-implementation, todo-comment, none-comparison, string-reference-comparison, duplicate-code

**억제**: 그 줄에 `# noqa`, `# nosec`, `// NOSONAR`, `codeanalyzer: ignore` 주석을 달면 그 줄의 발견 사항을 보고하지 않습니다.

## 한계

- XML은 토큰 분리와 지표 계산만 지원합니다. 내부 JavaScript 자동 추출과 XML 구문·보안 규칙 검사는 지원하지 않습니다.
- **AI 작성 여부는 판정하지 않습니다.** 코드만으로 작성자를 신뢰성 있게 가려내는 방법은 없고, 오탐은 사람을 잘못 의심하게 만듭니다. 스타일 지표는 리뷰를 돕는 참고용입니다.
- 보안 분석은 규칙 기반입니다. 데이터 흐름은 **함수 안의 변수 대입까지만** 따라가고, 함수나 파일을 넘나드는 taint 분석은 하지 않습니다. 그래서 놓치는 취약점이 있을 수 있습니다.
- 파서는 의미 분석(타입 검사, 이름 해석)을 하지 않습니다. switch/match의 패턴은 세부 구조 없이 건너뜁니다.
- Python에서 괄호가 닫히지 않은 오류가 있으면 CPython과 마찬가지로 그 뒤 전체가 하나의 논리적 줄이 되어 분석 범위가 줄어듭니다.

## 개발

```bash
mvn test                              # Decaf 과제 샘플을 포함한 코어 테스트
docker build -t code-analyzer:dev .   # JDK 17 + Maven 3.9 고정 환경에서 빌드와 테스트
```

Decaf 렉서는 컴파일러 수업의 어휘분석기 과제에서 시작했습니다. 과제 샘플과 기대 출력은 `src/test/resources/decaf`에 있습니다.
