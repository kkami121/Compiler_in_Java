import {$, el, icon, button, notify} from './ui.js';
import {file, language, loadFile, refresh, jump} from './editor.js';
import {renderResults, ruleEntry, outcome} from './results.js';

const access = $('access'), library = $('library'), content = $('content');
const source = $('source'), panel = $('results');
const limit = 1024 * 1024;
let key = '', catalog = [], afterLogin, revision = 0, dirty = false;
const errors = {
  400:'파일 이름과 입력 내용을 확인하세요.',401:'유효한 API 키를 입력하세요.',
  403:'서버에서 이 분석 모드를 허용하지 않습니다.',404:'기록이 없거나 보관 기간이 지났습니다.',
  409:'아직 결과를 받을 수 없습니다.',413:'파일 또는 요청이 너무 큽니다.',
  422:'이 코드를 분석할 수 없습니다.',429:'요청이 많습니다. 잠시 후 다시 시도하세요.',
  504:'분석 시간이 초과되었습니다.'
};

async function api(path, body, token = key) {
  const headers = token ? {'X-API-Key':token} : {};
  const options = {headers, cache:'no-store', signal:AbortSignal.timeout(60000)};
  if (body) {
    headers['Content-Type'] = 'application/json';
    options.method = 'POST';
    options.body = JSON.stringify(body);
  }
  let response;
  try {
    response = await fetch('/v1/'+path,options);
  } catch {
    throw new Error('서버에 연결할 수 없습니다. 실행 상태를 확인하세요.');
  }
  if (!response.ok) {
    if (response.status === 401 && token === key) disconnect();
    throw new Error(errors[response.status] || '서버에서 요청을 처리하지 못했습니다.');
  }
  return response.json();
}

async function perform(action) {
  try {await action();}
  catch (error) { notify(error.message); }
}

function connect(action) {
  if (key && action) return perform(action);
  afterLogin = action;
  $('error').textContent = '';
  $('logout').hidden = !key;
  access.showModal();
  $('token').focus();
}

function disconnect() {
  key = '';
  catalog = [];
  $('key').lastChild.textContent = 'API 키';
  library.close();
  access.close();
  invalidate();
}

$('key').onclick = () => connect();
$('logout').onclick = disconnect;
access.onclose = () => $('token').value = '';
$('auth').onsubmit = async event => {
  event.preventDefault();
  const token = $('token').value.trim();
  if (!token) return;
  const submit = event.submitter;
  submit.disabled = true;
  try {
    const rules = await api('rules',null,token);
    if (!access.open || token !== $('token').value.trim()) return;
    if (key && key!==token) invalidate();
    key = token;
    catalog = rules;
    $('key').lastChild.textContent = '키 연결됨';
    access.close();
    if (afterLogin) perform(afterLogin);
    else notify('API 키를 확인했습니다.');
  } catch (error) {
    $('error').textContent = error.message;
  } finally {submit.disabled = false;}
};

function showLibrary(title) {
  $('libTitle').textContent = title;
  content.replaceChildren();
  if (!library.open) library.showModal();
  content.scrollTop = 0;
}
library.onclose = () => content.replaceChildren();
$('rules').onclick = () => connect(() => {
  showLibrary('검사 규칙 · '+catalog.length);
  const input = el('input','search'), entries = el('div','');
  input.type = 'search';
  input.placeholder = '규칙 이름, ID, CWE 검색';
  input.setAttribute('aria-label',input.placeholder);
  const rules = catalog.map(ruleEntry);
  input.oninput = () => {
    const found = rules.filter(r=>r.textContent.toLowerCase().includes(input.value.trim().toLowerCase()));
    entries.replaceChildren(...(found.length ? found : ['검색 결과가 없습니다.']));
  };
  content.append(input,entries);
  input.oninput();
  input.focus();
});

const states = {completed:'완료',queued:'대기 중',running:'분석 중',failed:'실패',timed_out:'시간 초과'};
async function history() {
  showLibrary('리뷰 기록');
  const list = el('div','history','불러오는 중…');
  content.append(el('p','muted','현재 키의 최근 50건입니다. 기록에는 원본 코드를 표시하지 않습니다.'),list);
  try {
    const rows = await api('reviews');
    list.replaceChildren();
    if (!rows.length) list.append('아직 리뷰 기록이 없습니다.');
    for (const row of rows) {
      const title = (row.path || row.repository || row.id)+(row.fileCount>1 ? ' 외 '+(row.fileCount-1)+'개':'');
      const date = new Date(row.createdAt).toLocaleString('ko-KR');
      const status = row.summary ? outcome(row.summary) : states[row.status];
      list.append(button('',()=>perform(()=>inspect(row.id)),el('span','',title,el('small','path',date)),status,icon('down')));
    }
  } catch (error) {list.textContent = error.message;}
}
$('history').onclick = () => connect(history);

async function inspect(id) {
  const selected = key;
  const result = await api('reviews/'+id);
  if (!library.open || selected!==key || !content.querySelector('.history')) return;
  showLibrary('저장된 리뷰');
  const view = el('section','results');
  content.append(button('back',()=>perform(history),'← 기록 목록'),view);
  if (result.status==='completed') {
    renderResults(view,result,{download});
    view.prepend(el('div','note',result.files.map(f=>f.path).join(', ')));
  } else view.textContent = states[result.status]+' · '+(result.error || '목록에서 다시 확인하세요.');
}

function download(result,type) {
  perform(async()=>{
    const sarif = type==='SARIF';
    const doc = sarif ? await api('reviews/'+result.id+'/sarif') : result;
    const link = el('a','');
    link.href = URL.createObjectURL(new Blob([JSON.stringify(doc,null,2)],{type:'application/json'}));
    link.download = 'review-'+(result.id || 'example')+(sarif ? '.sarif' : '.json');
    link.click();
    setTimeout(()=>URL.revokeObjectURL(link.href),1000);
  });
}

function message(text) {
  panel.replaceChildren(el('div','resultHead',el('h2','','리뷰 결과')),
    el('div','empty',icon('code'),el('p','',text)));
}

function invalidate() {
  revision++;
  $('sample').hidden = true;
  $('run').disabled = false;
  refresh();
  message('리뷰를 실행하면 이곳에 결과가 표시됩니다.');
}

function replace(path,code) {
  if (dirty && !confirm('편집 중인 코드를 교체하시겠습니까?')) return false;
  loadFile(path,code);
  dirty = false;
  invalidate();
  return true;
}

async function example() {
  const current = revision;
  const data = await api('example',null,'');
  if (current!==revision || !replace(data.file.path,data.file.content)) return;
  $('sample').hidden = false;
  refresh(data.result.findings);
  renderResults(panel,data.result,{jump,download,example:true});
}
$('demo').onclick = () => perform(example);
source.oninput = () => {dirty = true; invalidate();};
$('language').onchange = () => {
  $('filename').textContent = file().path.replace(/\.[^.]*$/,language()==='Python'?'.py':'.java');
  invalidate();
};
$('fresh').onclick = () => {
  if (replace(language()==='Python'?'snippet.py':'Snippet.java','')) source.focus();
};
$('open').onclick = () => $('picker').click();
$('picker').onchange = () => perform(async()=>{
  const input = $('picker').files[0];
  if (!input) return;
  $('picker').value = '';
  if (!/\.(pyw?|java)$/i.test(input.name)) return notify('Python 또는 Java 파일을 선택하세요.');
  if (input.size>limit) return notify('1 MiB 이하의 파일을 선택하세요.');
  let code;
  try {code = new TextDecoder('utf-8',{fatal:true}).decode(await input.arrayBuffer());}
  catch {return notify('UTF-8 파일을 선택하세요.');}
  replace(input.name,code);
});

$('ai').onchange = () => $('aiNote').hidden = !$('ai').checked;
$('run').onclick = () => {
  if (!source.value.trim()) return notify('검사할 코드를 입력하세요.');
  if (new TextEncoder().encode(source.value).length>limit) return notify('코드를 1 MiB 이하로 줄이세요.');
  connect(run);
};

async function run() {
  const current = ++revision;
  const input = file(), ai = $('ai').checked;
  if (ai) {
    const lines = input.content.replace(/\n$/,'').split('\n');
    input.patch = '@@ -0,0 +1,'+lines.length+' @@\n+'+lines.join('\n+')+'\n';
  }
  $('run').disabled = true;
  $('sample').hidden = true;
  refresh();
  message(ai ? '규칙과 로컬 AI로 분석 중입니다…':'규칙 검사 중입니다…');
  try {
    let result = await api('reviews',{files:[input],options:{scope:'full',llm:ai?'local':'off'}});
    const deadline = Date.now()+180000;
    while (['queued','running'].includes(result.status)) {
      if (Date.now()>deadline) throw new Error('분석이 길어지고 있습니다. 리뷰 기록에서 다시 확인하세요.');
      await new Promise(resolve=>setTimeout(resolve,2000));
      if (current!==revision) return;
      result = await api('reviews/'+result.id);
    }
    if (current!==revision) return;
    if (result.status!=='completed') throw new Error(states[result.status]+' · '+(result.error || '분석에 실패했습니다.'));
    refresh(result.findings);
    renderResults(panel,result,{jump,download});
  } catch (error) {
    if (current===revision) message(error.message);
    else notify(error.message);
  } finally {
    if (current===revision) $('run').disabled = false;
  }
}

async function health() {
  try {
    await api('health',null,'');
    $('health').className = 'online';
    $('health').textContent = '서버 연결됨';
  } catch {
    $('health').className = 'offline';
    $('health').textContent = '연결 끊김';
  }
}
health();
setInterval(health,60000);
invalidate();
perform(example);
