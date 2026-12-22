# 코드 리뷰 평가 실행과 기준선 관리

[자동 생성 보고서](../../docs/evaluation.md)에서 먼저 규칙별 미탐과 오탐을 확인하세요. 평가 대상은 코드에 있는 문제를 발견하는 능력입니다. 작성자 추정과 학습은 수행하지 않습니다.

## 로컬에서 규칙 확인

저장소 루트에서 JDK 17의 `java`와 `javac`, Maven, Python 3.11 이상을 사용합니다. Python 패키지를 별도로 설치할 필요는 없습니다. 코어의 Java 8 호환성은 유지합니다.

```powershell
mvn -B install
python tools/evaluation/evaluate.py --quick
python -m unittest discover -s tools/evaluation -v
python tools/evaluation/evaluate.py
```

- `--quick`은 컴파일된 코어에 자체 예제만 넣습니다. 소스를 고친 뒤에는 다시 빌드하세요. Docker, DB, 네트워크 연결이 필요 없습니다.
- 단위 테스트는 정상 코어가 통과하는지 확인한 뒤 임시 폴더에 SQL 검사를 제거한 클래스만 컴파일합니다. 같은 명령이 `controls/sql-injection: tp 1 -> 0`으로 종료 코드 1을 반환해야 테스트가 통과합니다.
- 전체 실행은 [고정한 공개 ZIP](sources.json)을 처음에만 `data/evaluation/`으로 내려받고 매번 SHA-256을 확인합니다. 검증 실패 시 출처와 버전을 확인하세요. 원본은 Git과 Docker 빌드에서 제외하고 압축 안의 텍스트만 읽습니다. 표본 코드는 실행하지 않습니다.
- 기본값 `--llm recorded`는 기준선에 저장한 AI 실측값을 재사용합니다. 입력 프롬프트, 스키마, Llm 계열 클래스, 평가 코드나 모델 구성이 달라지면 재사용을 거부합니다. 전체 실행은 보고서와 `target/evaluation-candidate.json`을 갱신합니다.

## AI 모델과 프롬프트 재측정

Docker가 실행 중일 때 다음 명령을 사용합니다. 임시 네트워크와 Ollama 컨테이너에서 두 모델을 내려받고 평가 후 임시 컨테이너와 네트워크를 정리합니다. 이미지를 처음 받을 때와 CPU로 추론할 때는 수 분 이상 걸릴 수 있습니다.

```powershell
mvn -B install
mvn -B -f review-api/pom.xml -DskipTests package
python tools/evaluation/evaluate.py --llm isolated
```

[로컬 환경](../../local-review-guide.md)의 Ollama가 이미 실행 중이라면 위 두 빌드 후 아래 명령으로 모델을 재사용할 수 있습니다. `ollama list`에 없는 모델만 받으세요. Docker 볼륨에 남으며 실행 중인 다른 리뷰와 자원을 공유합니다.

```powershell
docker exec code-review-local-ollama-1 ollama list
docker exec code-review-local-ollama-1 ollama pull qwen2.5-coder:0.5b
docker exec code-review-local-ollama-1 ollama pull qwen2.5-coder:1.5b
python tools/evaluation/evaluate.py --llm local
```

[PromptTrial](../../review-api/src/test/java/io/github/kkami121/review/PromptTrial.java)은 0으로 나누기, 빈 목록, 권한 조건, null, 배열 경계, 세션 만료에 대해 Java와 Python 변경 예제 6쌍을 사용합니다. 2개 모델과 프롬프트 2종으로 총 48건을 요청합니다. 모델에는 정답을 전달하지 않습니다. 실제 PR, 공개 코퍼스, DB, 클라우드 키는 사용하지 않습니다.

- 기존 리뷰 파이프라인에서 신뢰도 0.7 이상으로 채택된 AI 지적만 셉니다. 운영 프롬프트와 근거·기존 방어 조건 확인 지시를 추가한 평가 전용 후보를 번갈아 호출합니다.
- 결함 사례는 변경 줄과 사전에 지정한 영문 주제어가 메시지에 모두 대응해야 성공입니다. 수정 사례는 지적이 하나라도 남으면 오탐입니다. 다른 유효한 지적이나 표현 차이가 있을 수 있으므로 결과는 수동 검토용입니다.
- 토큰과 API 비용은 파이프라인 집계값입니다. 지연은 규칙 분석 뒤 AI 처리 구간에서 재시도까지 포함합니다. 응답 편차와 장비 차이가 있으므로 시간은 비교용으로 기록하고 미완료 요청은 실패 처리합니다.

## 표본과 점수 해석

[OWASP Java](https://github.com/OWASP-Benchmark/BenchmarkJava)와 [Python](https://github.com/OWASP-Benchmark/BenchmarkPython)은 원본 expectedresults CSV에 있는 파일명과 라벨을 대조합니다. [NIST Juliet Java 1.3](https://samate.nist.gov/SARD/test-suites/111)은 [UnitTestBot 미러](https://github.com/UnitTestBot/juliet-java-test-suite)의 01 유형에서 bad와 개별 good 구현을 분리합니다. good 호출을 묶는 메서드는 제외합니다. 독립 메서드로 자르므로 클래스 외부의 문맥에 의존하는 검사는 한계가 있습니다.

[매핑](corpora.py)에 대응하는 CWE만 평가합니다. 해당 규칙이 같은 파일의 다른 줄을 지적해도 검출로 집계되므로 위치 정확도는 별도 검토가 필요합니다. 자체 예제는 각 규칙의 최소 동작을 확인하는 용도입니다. JDK와 CPython은 전체 지적 건수를 추적하며 개별 지적의 정답은 없습니다.

## CI와 기준선 변경

[GitHub Actions](../../.github/workflows/evaluation.yml)는 PR과 main 푸시에서 이전 커밋의 기준선을 사용합니다. 첫 도입 때만 현재 파일로 시작합니다. `--llm auto`는 AI 평가 구성이 바뀌면 임시 환경에서 재측정하며, 주간 예약과 수동 실행에서는 매번 재측정합니다. 결과물은 14일 보존합니다.

- 규칙 목록, 원본 버전, 표본 규모 또는 양성·음성 수가 바뀌거나 분석 오류 파일이 늘면 실패합니다.
- 같은 데이터셋의 같은 규칙에서 정탐이 감소하거나 오탐이 늘면 실패합니다. JDK·CPython에서도 규칙별 지적 증가를 검토 대상으로 지정합니다. 정당한 검출 증가일 수도 있습니다.
- AI를 재측정할 때 모델 ID와 조합, 표본 수를 확인합니다. 검출 감소, 오탐 증가, API 비용 증가, 미완료가 발생하면 실패합니다. 저장된 결과를 재사용한 실행에서는 새 AI 성능을 확인할 수 없습니다.

기준선은 자동으로 덮어쓰지 않습니다. 개선을 확인한 뒤 후보와 [기준선](baseline.json)의 차이, 보고서, 변경 사유를 함께 검토합니다. 승인한 결과만 아래와 같이 반영하고 다시 평가합니다. 표본이나 측정 기준을 변경하면 이전 집단과 직접 비교할 수 없으므로 별도로 검토해야 합니다.

```powershell
git diff --no-index tools/evaluation/baseline.json target/evaluation-candidate.json
Copy-Item -LiteralPath target/evaluation-candidate.json -Destination tools/evaluation/baseline.json
python tools/evaluation/evaluate.py
```
