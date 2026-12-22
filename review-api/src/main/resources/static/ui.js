const paths = {
  code:'m8 6-6 6 6 6m8-12 6 6-6 6m-2-15-4 18',
  history:'M3 4v6h6M3 10a9 9 0 1 1 1 7M12 7v5l3 2',
  book:'M12 6Q7 3 2 5v14q5-2 10 1 5-3 10-1V5Q17 3 12 6v14',
  key:'M11 14a6 6 0 1 0-1-4l-8 8v4h4v-3h3v-3ZM17 7h.1',
  reset:'M3 4v6h6m-6 0a9 9 0 1 1 1 7',
  spark:'M10 4Q11 13 19 13 11 14 10 22 9 14 2 13 9 12 10 4ZM19 2v6m-3-3h6',
  upload:'M12 16V3m-5 5 5-5 5 5M4 15v5q0 1 1 1h14q1 0 1-1v-5',
  download:'M12 3v13m-5-5 5 5 5-5M4 15v5q0 1 1 1h14q1 0 1-1v-5',
  play:'M6 4q0-1.6 1.5-.8l13 8q1.2.8 0 1.6l-13 8Q6 22 6 20Z',
  plus:'M12 4v16M4 12h16', close:'m6 6 12 12M18 6 6 18', down:'m6 9 6 6 6-6',
  copy:'M9 9h12v12H9ZM15 5V3H3v12h2',
  expand:'M4 9V4h5m6 0h5v5M4 15v5h5m6 0h5v-5',
  bulb:'M9 17c0-4-4-4-4-9a7 7 0 0 1 14 0c0 5-4 5-4 9ZM10 21h4',
  high:'M21 12a9 9 0 1 1-18 0 9 9 0 1 1 18 0ZM12 7v6m0 3v.2',
  medium:'M10 4q2-3 4 0l8 14q1 2-2 2H4q-3 0-2-2ZM12 9v4m0 3v.2',
  low:'M21 12a9 9 0 1 1-18 0 9 9 0 1 1 18 0ZM12 16v-5m0-3v-.2',
  done:'m5 12 4 4L20 5', shield:'M12 2 3 6v5q0 7 9 11 9-4 9-11V6ZM8 12l3 3 5-6'
};

export function icon(name) {
  const svg = document.createElementNS('http://www.w3.org/2000/svg','svg');
  const path = document.createElementNS(svg.namespaceURI,'path');
  svg.setAttribute('viewBox','0 0 24 24');
  svg.setAttribute('aria-hidden','true');
  path.setAttribute('d',paths[name]);
  if (name === 'play') path.setAttribute('fill','currentColor');
  svg.append(path);
  return svg;
}

export const $ = id => document.getElementById(id);
export function el(tag, cls, ...children) {
  const node = document.createElement(tag);
  node.className = cls;
  node.append(...children);
  return node;
}

export function button(cls, action, ...children) {
  const node = el('button',cls,...children);
  node.onclick = action;
  return node;
}

let timeout;
export function notify(message) {
  const toast = $('toast');
  const host = document.querySelector('dialog[open]') || document.body;
  host.append(toast);
  toast.textContent = message;
  toast.hidden = false;
  clearTimeout(timeout);
  timeout = setTimeout(() => toast.hidden = true, 3400);
}

export async function copy(text) {
  try {
    await navigator.clipboard.writeText(text);
    notify('복사했습니다.');
  } catch {
    notify('브라우저의 클립보드 권한을 확인하세요.');
  }
}

document.querySelectorAll('[data-icon]').forEach(node => node.replaceWith(icon(node.dataset.icon)));
document.querySelectorAll('[data-close]').forEach(node => node.onclick = () => node.closest('dialog').close());
