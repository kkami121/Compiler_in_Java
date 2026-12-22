# Code Analyzer

Java와 Python 소스 코드를 정적 분석하는 Java 라이브러리이자 CLI이자 Docker 이미지입니다. JavaScript·JSX(React)·TypeScript·TSX(React)·XML·Decaf는 토큰 분리와 지표를 지원합니다. 사람이 쓴 코드와 AI가 생성한 코드를 리뷰할 때 쓰도록 만들었습니다.

## 폴더 구성

| 폴더 | 역할 | Git 포함 여부 |
| --- | --- | --- |
| `src/main/java/` | 어휘·구문 분석기, 지표·보안 규칙, CLI와 HTTP API의 Java 구현 | 포함 |
| `src/test/java/`, `src/test/resources/` | JUnit 테스트, Decaf 샘플, SARIF 2.1.0 검증 스키마 | 포함 |
| `tools/` | AI 작성 코드 검토 실험의 특징 추출·모델 비교 Python 스크립트와 자체 테스트 | 포함 (`__pycache__/` 제외) |
| `data/origin/` | 출처 라벨을 적은 매니페스트, 가져온 코드 샘플, 특징 CSV와 평가 보고서 등 로컬 실험 데이터 | 제외 |
| `target/` | Maven 빌드가 생성한 JAR, 컴파일 결과, 테스트 보고서, API 문서 | 제외; `mvn package`로 재생성 |
| `.vscode/` | 에디터 실행 설정 | 포함 (코드 실행에는 필수 아님) |

`data/origin/`과 `target/`은 `.gitignore`에 등록돼 있습니다. 새로 받은 저장소에는 이 폴더가 없을 수 있습니다.

| 기능 | 내용 |
|---|---|
| **토큰 분리** | 직접 구현한 렉서입니다. Python의 `INDENT`/`DEDENT`, f-string(PEP 701), Java 텍스트 블록, JavaScript 문자열·정규식·JSX 마크업을 처리합니다. |
| **구문분석** | Java·Python 재귀 하강 파서가 공통 형태의 AST를 만듭니다. 오류가 있어도 다음 문장부터 분석을 계속합니다. |
| **난이도 측정** | 순환 복잡도, Halstead, 중첩 깊이, 줄 수를 계산해 `EASY`~`VERY_HARD` 등급을 매깁니다. |
| **품질 규칙** | 14개. 빈 catch, 도달할 수 없는 코드, 가변 기본 인자, 쓰지 않는 import, 미구현 placeholder, 중복 코드 등. |
| **보안 규칙** | 15개, CWE 번호 포함. SQL·명령어·코드 주입, 하드코딩된 비밀값, 안전하지 않은 역직렬화, 취약한 해시와 암호, TLS 검증 끄기, XXE 등. |
| **클론 탐지** | 토큰을 정규화해 복사 코드(Type-1/2)를 찾고, 두 소스의 유사도를 계산합니다. |
| **스타일 지표** | Java·Python의 문서화 비율, 타입 힌트 비율, 이름 규칙 일관성. ⚠️ 작성자(사람/AI)를 판정하는 기능이 **아닙니다**. |

런타임 의존성이 없고 Java 8 이상에서 동작합니다.

| 언어 | 확장자 | 토큰·지표·클론 | 구문·품질·보안 규칙 |
| --- | --- | --- | --- |
| Java, Python | `.java`, `.py`, `.pyw` | 지원 | 지원 |
| JavaScript | `.js`, `.mjs`, `.cjs` | 지원 | 미지원 |
| React JSX | `.jsx` | 지원 | 미지원 |
| TypeScript | `.ts`, `.mts`, `.cts` | 지원 | 미지원 |
| React TSX | `.tsx` | 지원 | 미지원 |
| XML | `.xml` | 지원 | 미지원 |
| Decaf | `.decaf`, `.frag` | 지원 | 미지원 |

React는 별도 프로그래밍 언어가 아니라 JavaScript 안에 마크업을 쓰는 JSX 문법을 사용합니다. API에서 `language: "react"`는 JSX로 처리하고 TypeScript React 파일은 `language: "tsx"` 또는 `.tsx` 파일 이름을 사용하세요. `/languages`의 `syntaxAndRules`와 `/analyze`의 `rulesApplied`로 규칙 검사 적용 여부를 확인할 수 있습니다. JavaScript 계열의 함수·복잡도 지표는 토큰에 기반한 근사치이며, 템플릿 문자열 안의 `${...}`는 하나의 문자열 토큰으로 셉니다. **새 언어의 AI 작성 여부를 판정하는 모델은 아직 없습니다.**

## 검증 결과

| 대상 | 규모 | 렉서 오류 | 파서 오류 | 크래시 | 분석 속도 |
|---|---|---|---|---|---|
| JDK 17 소스 전체 | 14,215개 파일, 470만 줄 | 0 | 0 | 0 | 약 28만 줄/초 |
| CPython 3.14 표준 라이브러리 | 3,602개 파일, 99만 줄 | 1 (CPython이 일부러 넣은 잘못된 코드) | 0 | 0 | 약 16만 줄/초 |

보안 규칙은 이 두 코드베이스에 돌려 오탐을 줄였습니다. JDK에서 하드코딩 비밀값 오탐은 0건입니다.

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

### 변경 줄 리뷰와 SARIF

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

SARIF는 UTF-16 코드 단위로 열을 세고 끝 열은 마지막 문자 다음 위치입니다. 원래 심각도는 `properties.severity`에 보존합니다. [OASIS SARIF 2.1.0 스키마](https://github.com/oasis-tcs/sarif-spec/blob/main/sarif-2.1/schema/sarif-schema-2.1.0.json)를 `src/test/resources/sarif-schema-2.1.0.json`에 두고 테스트에서 검증합니다. [GitHub code scanning](https://docs.github.com/en/code-security/reference/code-scanning/sarif-files/sarif-support) 업로드와 PR 댓글 게시 기능은 아직 포함하지 않습니다.

### AI 작성 코드 검토용 평가 실험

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
mvn test                              # Decaf 과제 샘플을 포함한 전체 테스트
docker build -t code-analyzer:dev .   # JDK 17 + Maven 3.9 고정 환경에서 빌드와 테스트
```

Decaf 렉서는 컴파일러 수업의 어휘분석기 과제에서 시작했습니다. 과제 샘플과 기대 출력은 `src/test/resources/decaf`에 있습니다.
