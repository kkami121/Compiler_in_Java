import {el, icon, button, copy} from './ui.js';

const titles = new Map(Object.entries({
  'empty-catch':'비어 있는 예외 처리', 'broad-exception':'지나치게 넓은 예외 처리',
  'long-function':'긴 함수', 'high-complexity':'높은 분기 복잡도', 'deep-nesting':'깊은 중첩',
  'too-many-parameters':'과도한 매개변수', 'mutable-default-argument':'변경 가능한 기본 인자',
  'unused-import':'사용하지 않는 import', 'unreachable-code':'도달할 수 없는 코드',
  'todo-comment':'미해결 작업 표시', 'placeholder-implementation':'미완성 구현',
  'none-comparison':'None 비교 방식', 'string-reference-comparison':'문자열 참조 비교',
  'duplicate-code':'중복 코드', 'sql-injection':'SQL 인젝션 위험',
  'command-injection':'명령어 삽입 위험', 'code-injection':'동적 코드 실행',
  'hardcoded-secret':'인증 정보 하드코딩', 'insecure-deserialization':'안전하지 않은 역직렬화',
  'weak-hash':'취약한 해시 알고리즘', 'weak-cipher':'취약한 암호화 알고리즘',
  'insecure-random':'예측 가능한 난수', 'tls-verification-disabled':'TLS 인증서 검증 비활성화',
  'xml-external-entities':'XML 외부 엔티티 허용', 'debug-mode-enabled':'디버그 모드 활성화',
  'insecure-temp-file':'안전하지 않은 임시 파일', 'bind-all-interfaces':'모든 네트워크 인터페이스에 바인딩',
  'missing-timeout':'요청 시간 제한 누락', 'stack-trace-exposure':'스택 추적 정보 노출'
}));
const guide = new Map(Object.entries({
  'empty-catch':['발생한 예외를 처리하지 않고 무시합니다.','실패를 처리하거나 원인을 포함해 상위 호출자에게 전달하세요.'],
  'broad-exception':['서로 다른 오류가 같은 예외 처리 경로로 들어갑니다.','복구할 수 있는 예외 유형만 지정하세요.'],
  'long-function':['함수가 설정된 줄 수를 초과합니다.','입력과 출력이 명확한 작업을 별도 함수로 분리하세요.'],
  'high-complexity':['조건에 따라 실행 경로가 많이 나뉩니다.','독립적인 판단을 함수로 분리하고 각 경로를 테스트하세요.'],
  'deep-nesting':['중첩된 블록이 많아 주 실행 흐름을 따라가기 어렵습니다.','유효하지 않은 입력을 먼저 처리하고 일찍 반환하세요.'],
  'too-many-parameters':['함수에 전달하는 개별 인자가 많습니다.','관련 값을 하나의 객체로 묶으세요.'],
  'mutable-default-argument':['같은 기본 객체를 여러 호출에서 공유할 수 있습니다.','기본값으로 None을 사용하고 함수 안에서 새 컬렉션을 만드세요.'],
  'unused-import':['가져온 이름을 코드에서 사용하지 않습니다.','모듈을 불러올 때 필요한 초기화가 실행되는지 확인한 뒤 불필요한 import를 제거하세요.'],
  'unreachable-code':['실행을 끝내는 구문 뒤에 코드가 있습니다.','필요한 작업을 종료 구문 앞으로 이동하세요.'],
  'todo-comment':['주석에 처리하지 않은 작업이 남아 있습니다.','작업을 완료하거나 이슈로 등록하세요.'],
  'placeholder-implementation':['함수 본문이 비어 있거나 임시로 작성되어 있습니다.','기대 동작을 구현하고 결과를 테스트하세요.'],
  'none-comparison':['값 비교 연산이 사용자 정의 비교 함수를 호출할 수 있습니다.','None과 비교할 때는 is 또는 is not을 사용하세요.'],
  'string-reference-comparison':['Java에서 ==는 두 문자열이 같은 객체인지 비교합니다.','내용을 비교하려면 null을 처리하는 Objects.equals를 사용하세요.'],
  'duplicate-code':['여러 위치에서 같은 로직이 반복됩니다.','공통 동작을 추출한 뒤 각각의 호출 경로를 테스트하세요.'],
  'command-injection':['명령어에 신뢰할 수 없는 값이 들어갈 수 있습니다.','실행 파일을 고정하고 검증한 인자를 셸을 거치지 않고 전달하세요.'],
  'code-injection':['동적 실행 구문이 입력값을 코드로 실행할 수 있습니다.','입력 형식을 제한하고 해당 형식의 파서로 데이터를 읽으세요.'],
  'insecure-deserialization':['역직렬화 중 의도하지 않은 코드가 실행될 수 있습니다.','데이터만 담는 형식을 사용하고 입력 구조를 검증하세요.'],
  'weak-cipher':['취약한 암호 알고리즘이나 운용 모드가 선택됐습니다.','인증된 암호화를 사용하고 같은 키에서 nonce를 재사용하지 마세요.'],
  'insecure-random':['보안 토큰 생성에 일반 난수 생성기가 사용됩니다.','암호학적으로 안전한 난수 생성기로 토큰을 만드세요.'],
  'tls-verification-disabled':['서버 인증서나 호스트 이름 검증을 건너뜁니다.','신뢰할 수 있는 인증기관을 설정하고 서버 검증을 활성화하세요.'],
  'xml-external-entities':['XML 파서가 외부 엔티티를 읽을 수 있습니다.','DTD를 거부하고 외부 엔티티 처리를 끄세요.'],
  'debug-mode-enabled':['디버그 출력에 내부 정보가 포함될 수 있습니다.','배포 환경의 디버그 모드를 끄세요.'],
  'insecure-temp-file':['임시 파일을 만들기 전에 경로부터 선택합니다.','고유한 임시 파일을 생성과 동시에 여는 API를 사용하세요.'],
  'bind-all-interfaces':['서비스가 모든 네트워크 인터페이스에서 요청을 받습니다.','로컬 접근만 필요하면 루프백 주소에 바인딩하세요.'],
  'stack-trace-exposure':['예외 추적 정보에 내부 구현이 드러날 수 있습니다.','응답은 일반적인 오류 메시지로 제한하고 추적용 식별자를 기록하세요.'],
  'sql-injection':['외부 입력이 SQL 문자열에 직접 포함되면 쿼리의 의도가 바뀔 수 있습니다.',
    'SQL과 입력값을 분리하고 매개변수 바인딩을 사용하세요.',
    'sql = "SELECT * FROM users WHERE id = ?"\ncursor.execute(sql, (user_id,))'],
  'weak-hash':['MD5나 SHA-1은 보안 목적의 해시로 사용하기에 취약합니다.',
    '비밀번호 저장에는 Argon2id 등 전용 해시 함수를 사용하세요. 일반 무결성 검사에는 SHA-256을 고려하세요.'],
  'hardcoded-secret':['소스에 인증 정보를 직접 적으면 저장소나 배포 파일에 노출될 수 있습니다.',
    '비밀 관리 도구나 환경 변수에서 값을 불러오세요. 실제 키가 노출됐다면 교체하세요.',
    'import os\napi_key = os.environ["API_KEY"]'],
  'missing-timeout':['응답이 늦어지면 요청이 오랫동안 자원을 점유할 수 있습니다.',
    '연결과 응답에 시간 제한을 설정하고 시간 초과 예외를 처리하세요.',
    'response = requests.get(\n    url, headers=headers, timeout=(3, 10)\n)']
}));

const levels = new Map([['CRITICAL','심각'],['HIGH','높음'],['MEDIUM','보통'],['LOW','낮음'],['INFO','정보']]);
const severity = item => item.severity.toUpperCase();
const fromAI = item => item.source === 'llm';
const aiCategory = item => ({bug:'버그',security:'보안',performance:'성능',maintainability:'유지보수성'}[item.category] || item.category);
const security = item => item.category.toLowerCase() === 'security';

export function outcome(summary) {
  if (!summary.complete) return '검사 미완료';
  if (!summary.passed) return '검토 필요';
  if (Object.values(summary.llmSeverityCounts || {}).some(n=>n>0)) return 'AI 의견 확인';
  return '기준 통과';
}

function badge(level) {
  return el('span','badge '+level.toLowerCase(),levels.get(level) || level);
}

export function ruleEntry(rule) {
  const text = guide.get(rule.id);
  return el('details','rule',
    el('summary','',badge(rule.defaultSeverity),titles.get(rule.id) || rule.name),
    el('small','',[rule.id,rule.cwe].filter(Boolean).join(' · ')),
    el('p','',text?.[0] || rule.description),el('p','',text?.[1] || rule.remediation));
}

function detail(item, example) {
  const ai = fromAI(item);
  const tip = !ai && guide.get(item.ruleId);
  const tags = ai ? ['AI 의견',aiCategory(item),item.cwe,'모델 신뢰도 '+Math.round(item.confidence*100)+'%']
    : [security(item) ? '보안 규칙' : '품질 규칙',item.cwe,item.ruleId];
  const body = el('div','detail',el('small','meta',tags.filter(Boolean).join('  ·  ')),
    el('p','',tip?.[0] || item.message));
  if (!tip && !item.remediation) return body;
  const fix = el('div','fix',el('strong','',icon('bulb'),'수정 제안'),el('p','',tip?.[1] || item.remediation));
  if (example && tip?.[2]) {
    const btn = button('mini',()=>copy(tip[2]),icon('copy'));
    btn.title = '수정 예제 복사';
    fix.append(el('div','snippet', el('pre','',tip[2]),btn));
  }
  body.append(fix);
  return body;
}

export function renderResults(panel, result, {jump, download, example = false} = {}) {
  const items = result.findings;
  const heading = el('div','resultHead',el('h2','','리뷰 결과'),el('b','total',items.length));
  const summary = result.summary;
  heading.append(el('span','outcome',icon('shield'),outcome(summary)));
  const menu = el('details','export',el('summary','',icon('download'), '내보내기',icon('down')));
  const choices = el('div','menu');
  for (const type of result.id ? ['JSON','SARIF'] : ['JSON']) {
    choices.append(button('',()=>{menu.open = false; download(result,type);},type==='JSON' ? 'JSON 전체 결과' : 'SARIF 규칙 결과'));
  }
  menu.append(choices);
  menu.onfocusout = e => {if (!menu.contains(e.relatedTarget)) menu.open = false;};
  heading.append(menu);
  const stats = el('div','stats');
  const tabs = el('div','tabs');
  const list = el('div','issues');
  panel.replaceChildren(heading,stats);
  const notes = result.files.filter(f=>!f.rulesApplied || f.errors).map(f =>
    f.path+' · '+(f.errors ? '구문·어휘 오류 '+f.errors+'건' : '규칙 미적용 ('+(f.reason || '제외')+')'));
  if (result.llm) {
    const ai = result.llm;
    notes.push((ai.mode==='local'?'로컬 AI':'클라우드 AI')+' · '+ai.model+' · '+({completed:'검사 완료',partial:'일부 검사',skipped:'건너뜀'}[ai.status])
      +(ai.reason ? ' ('+ai.reason+')' : ''));
    if (items.some(fromAI)) notes.push('AI 의견은 직접 확인하세요. 모델 신뢰도는 정확도를 보장하지 않습니다.');
  }
  if (notes.length) panel.append(el('div','note',notes.join('\n')));
  panel.append(tabs,list);
  let active = '전체', filter = null;
  const groups = new Map([['전체',()=>true],['보안',security],['품질',i=>!security(i) && !fromAI(i)],['AI 의견',fromAI]]);

  function draw() {
    const group = items.filter(groups.get(active));
    const visible = group.filter(i=>!filter || severity(i)===filter);
    stats.replaceChildren();
    for (const [level,label] of levels) {
      if (['CRITICAL','INFO'].includes(level) && !items.some(i=>severity(i)===level)) continue;
      const count = group.filter(i=>severity(i)===level).length;
      const symbol = ['LOW','INFO'].includes(level) ? 'low' : level==='MEDIUM' ? 'medium' : 'high';
      const btn = button(level.toLowerCase(),()=>{filter = filter===level ? null : level;draw();},
        icon(symbol),label,el('b','',count));
      btn.setAttribute('aria-pressed',level===filter);
      stats.append(btn);
    }
    tabs.replaceChildren();
    for (const [name,test] of groups) {
      const btn = button('',()=>{active=name;filter=null;draw();},name,el('span','',items.filter(test).length));
      btn.setAttribute('aria-pressed',name===active);
      tabs.append(btn);
    }
    list.scrollTop = 0;
    list.replaceChildren();
    let opened;
    function select(row,item) {
      if (opened) {
        opened.lastChild.remove();
        opened.firstChild.setAttribute('aria-expanded',false);
      }
      opened = opened===row ? null : row;
      jump?.(opened ? item : null);
      if (!opened) return;
      row.append(detail(item,example));
      row.firstChild.setAttribute('aria-expanded',true);
      if (row.offsetTop < list.scrollTop || row.offsetTop + row.offsetHeight > list.scrollTop + list.clientHeight) {
        list.scrollTop = Math.min(row.offsetTop,Math.max(0,row.offsetTop + row.offsetHeight-list.clientHeight));
      }
    }
    if (!visible.length) {
      jump?.(null);
      const message = !summary.complete ? '검사하지 못한 부분을 확인하세요.'
        : !result.llm && active==='AI 의견' ? '로컬 AI를 켜고 리뷰를 실행하세요.' : '표시할 지적 사항이 없습니다.';
      list.append(el('p','empty',message));
    }
    for (const item of visible) {
      const title = fromAI(item) ? 'AI · '+aiCategory(item) : titles.get(item.ruleId) || item.ruleId;
      const row = el('article','');
      const trigger = button('issue',()=>select(row,item),badge(severity(item)),el('strong','',title),
        el('span','line', 'L'+item.line),icon('down'));
      trigger.setAttribute('aria-expanded',false);
      if (!jump) trigger.querySelector('strong').append(el('small','path',item.path));
      row.append(trigger);
      list.append(row);
    }
    if (visible.length) select(list.firstChild,visible[0]);
  }
  draw();
}
