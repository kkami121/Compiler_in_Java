import { $, el, copy } from './ui.js';

const source = $('source');
const paint = $('paint');
const gutter = $('numbers');
const keywords = new Set(('as assert async await break class continue def del elif else except finally for from global if import in is lambda nonlocal not or and pass raise return try while with yield True False None abstract boolean byte case catch char const default do double enum extends final float implements instanceof int interface long native new package private protected public short static super switch synchronized this throw throws transient void volatile true false null String var record').split(' '));

// Display only. The server's parser is authoritative for review locations.
function highlight(row, text, python) {
  const pattern = /#|\/\/|"(?:\\.|[^"\\])*"|'(?:\\.|[^'\\])*'|\b[A-Za-z_]\w*|\b\d+|[=+*/<>!-]+/g;
  let start = 0;
  for (const match of text.matchAll(pattern)) {
    const word = match[0];
    const end = match.index + word.length;
    if (word === (python ? '#' : '//')) {
      row.append(text.slice(start,match.index),el('span','comment',text.slice(match.index)));
      return;
    }
    const type = keywords.has(word) ? 'kw' : /^['"]/.test(word) ? 'str'
      : /^\d/.test(word) ? 'num' : text[end] === '(' ? 'fn' : /^\W/.test(word) ? 'op' : '';
    if (!type) continue;
    row.append(text.slice(start,match.index),el('span',type,word));
    start = end;
  }
  row.append(text.slice(start));
}

export const language = () => $('language').value;
export const file = () => ({path:$('filename').textContent, content:source.value});
let lines = [];
let marks = new Map();
let selected;

export function paintCode() {
  const height = parseFloat(getComputedStyle(source).lineHeight);
  const first = Math.max(0,Math.floor(source.scrollTop / height)-1);
  const last = Math.min(lines.length,first + Math.ceil(source.clientHeight / height)+3);
  const offset = first * height - source.scrollTop;
  paint.style.transform = 'translate('+(-source.scrollLeft)+'px,'+offset+'px)';
  gutter.style.transform = 'translateY('+offset+'px)';
  const rows = [], numbers = [];
  for (let i = first; i < last; i++) {
    const cls = (marks.get(i+1) || '') + (selected === i+1 ? ' selected' : '');
    const row = el('div',cls);
    if (lines[i].length < 3000) highlight(row,lines[i],language() === 'Python');
    else row.textContent = lines[i];
    rows.push(row);
    numbers.push(el('div',cls,i+1));
  }
  paint.replaceChildren(...rows);
  gutter.replaceChildren(...numbers);
}

export function refresh(findings = []) {
  lines = source.value.split('\n');
  marks = new Map();
  source.closest('.editor').classList.toggle('wide-gutter',lines.length > 999);
  for (const item of findings) {
    if (!marks.has(item.line)) marks.set(item.line,item.severity.toLowerCase());
  }
  selected = undefined;
  $('size').textContent = lines.length + '줄';
  $('filetype').hidden = language() !== 'Python';
  position();
  paintCode();
}

export function loadFile(path, content) {
  $('filename').textContent = path;
  $('language').value = /\.java$/i.test(path) ? 'Java' : 'Python';
  source.value = content;
  source.setSelectionRange(0,0);
  source.scrollTop = source.scrollLeft = 0;
  refresh();
}

export function jump(item) {
  selected = item?.line;
  if (selected) {
    const h = parseFloat(getComputedStyle(source).lineHeight);
    const top = (selected - 1) * h;
    if (top < source.scrollTop || top + h + 36 > source.scrollTop + source.clientHeight) {
      source.scrollTop = Math.max(0, top - source.clientHeight/3);
    }
    source.scrollLeft = 0;
  }
  paintCode();
}

function position() {
  const before = source.value.slice(0,source.selectionStart);
  $('position').textContent = 'Ln ' + before.split('\n').length + ', Col ' + (before.length-before.lastIndexOf('\n'));
}
source.onscroll = paintCode;
source.onselectionchange = position;
new ResizeObserver(paintCode).observe(source);
$('copy').onclick = () => copy(source.value);
$('expand').onclick = () => {
  const expanded = document.body.classList.toggle('expanded');
  $('expand').setAttribute('aria-pressed',expanded);
  $('expand').title = expanded ? '편집기 축소' : '편집기 확대';
};
document.addEventListener('keydown',event => {
  if (event.key === 'Escape' && document.body.classList.contains('expanded')) $('expand').click();
});
