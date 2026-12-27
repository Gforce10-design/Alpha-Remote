import { getLanguage, onLanguageChange } from './i18n.js';

export function isMobileViewer(client) {
  return /Android|iPhone|iPad|iPod/i.test(client.userAgent) ||
    (/Mac/i.test(client.platform) && client.maxTouchPoints > 1);
}

// A prefix is a separate, unmodified key. No local screenshot chord is pressed.
const prefixes = ['F6', 'F7', 'F8', 'F9', 'off'];
const pref = 'alpharemote.shortcutPrefix';
export const shortcuts = [
  ['3', '전체 캡처', 'Full screen', '⌘⇧3', ['MetaLeft', 'ShiftLeft', 'Digit3']],
  ['4', '영역 캡처', 'Selection', '⌘⇧4', ['MetaLeft', 'ShiftLeft', 'Digit4']],
  ['5', '캡처 도구', 'Screenshot', '⌘⇧5', ['MetaLeft', 'ShiftLeft', 'Digit5']],
  ['A', '앱 전환', 'Switch app', '⌘ Tab', ['MetaLeft', 'Tab']],
  ['S', '검색', 'Spotlight', '⌘ Space', ['MetaLeft', 'Space']],
  ['K', '입력 소스', 'Input source', '⌃ Space', ['ControlLeft', 'Space']],
  ['T', '새 탭', 'New tab', '⌘ T', ['MetaLeft', 'KeyT']],
  ['W', '탭 닫기', 'Close tab', '⌘ W', ['MetaLeft', 'KeyW']],
  ['X', '작업 취소', 'Escape', 'Esc', ['Escape']],
];
const desktopActions = [
  ['A', '앱 전환', 'Switch app', 'Alt Tab', ['AltLeft', 'Tab']],
  ['S', '검색', 'Search', 'Win S', ['MetaLeft', 'KeyS']],
  ['K', '입력 소스', 'Input source', 'Win Space', ['MetaLeft', 'Space']],
  ['T', '새 탭', 'New tab', 'Ctrl T', ['ControlLeft', 'KeyT']],
  ['W', '탭 닫기', 'Close tab', 'Ctrl W', ['ControlLeft', 'KeyW']],
  ['X', '작업 취소', 'Escape', 'Esc', ['Escape']],
];
const windows = [
  ['3', '전체 캡처', 'Full screen', 'Win PrtSc', ['MetaLeft', 'PrintScreen']],
  ['4', '영역 캡처', 'Selection', 'Win ⇧ S', ['MetaLeft', 'ShiftLeft', 'KeyS']],
  ['5', '창 캡처', 'Window', 'Alt PrtSc', ['AltLeft', 'PrintScreen']],
  ...desktopActions,
];
const linux = [
  ['3', '캡처', 'Screenshot', 'PrtSc', ['PrintScreen']],
  ['4', '영역 캡처', 'Selection', '⇧ PrtSc', ['ShiftLeft', 'PrintScreen']],
  ['5', '창 캡처', 'Window', 'Alt PrtSc', ['AltLeft', 'PrintScreen']],
  desktopActions[0],
  ['S', '런처', 'Launcher', 'Super', ['MetaLeft']],
  ['K', '입력 소스', 'Input source', 'Super Space', ['MetaLeft', 'Space']],
  ...desktopActions.slice(3),
];
const android = [
  ['X','뒤로','Back','Esc',['Escape']],
  ['H','홈','Home','Home',['Home']],
  ['A','최근 앱','Recent apps','Apps',['AppSwitch']],
];
export function actionsFor(platform) {
  if (platform === 'android') return android;
  if (platform === 'ios') return [];
  return platform === 'windows' ? windows : platform === 'linux' ? linux : shortcuts;
}
const platformName = (platform) => ({windows: 'Windows', linux: 'Linux', macos: 'Mac', android:'Android', ios:'iOS'})[platform] || 'PC';
const modifiers = [
  ['ControlLeft', '⌃ Ctrl'], ['AltLeft', '⌥ Alt'], ['ShiftLeft', '⇧ Shift'], ['MetaLeft', '⌘ Cmd'],
];
const otherKeys = ['PrintScreen', 'Tab', 'Space', 'Enter', 'Escape', 'Backspace', 'Delete',
  'ArrowLeft', 'ArrowUp', 'ArrowRight', 'ArrowDown', 'Home', 'End', 'PageUp', 'PageDown',
  ...Array.from({ length: 12 }, (_, i) => 'F' + (i + 1)),
  ...Array.from('ABCDEFGHIJKLMNOPQRSTUVWXYZ', c => 'Key' + c),
  ...Array.from('0123456789', c => 'Digit' + c)];

// Android's virtual keyboards (including DeX input forwarded by a phone)
// can emit a logical key without a physical scan code. Only resolve menu keys.
export function menuCode(event) {
  if (event.code && event.code !== 'Unidentified') return event.code;
  const key = event.key || '';
  if (/^F[6-9]$/.test(key)) return key;
  if (/^[345]$/.test(key)) return 'Digit' + key;
  if (/^[a-z]$/i.test(key)) return 'Key' + key.toUpperCase();
  if (event.keyCode >= 117 && event.keyCode <= 120) return 'F' + (event.keyCode - 111);
  if (event.keyCode >= 51 && event.keyCode <= 53) return 'Digit' + (event.keyCode - 48);
  return '';
}

export function aliasFor(event, platform = 'macos') {
  if (event.ctrlKey || event.altKey || event.metaKey || event.shiftKey || event.isComposing) return null;
  const code = menuCode(event);
  const alias = /^(?:Digit|Numpad)[345]$|^Key[A-Z]$/.test(code) ? code.slice(-1) : '';
  return actionsFor(platform).find(([key]) => key === alias) ?? null;
}

function node(tag, text, className) {
  const item = document.createElement(tag);
  if (text) item.textContent = text;
  if (className) item.className = className;
  if (tag === 'button') item.type = 'button';
  return item;
}

export function installRemoteKeys({ stage, input, touchViewer, current, notify, onPrefix, platform = () => 'macos', transfer }) {
  const viewer = document.getElementById('viewer');
  const connection = document.getElementById('connection');
  const panel = document.getElementById('panel');
  const mobile = touchViewer || isMobileViewer(navigator);
  const launcher = node('button', '⌘');
  launcher.id = 'remoteKeysButton';
  launcher.setAttribute('aria-haspopup', 'dialog');
  launcher.setAttribute('aria-controls', 'remoteKeys');
  launcher.setAttribute('aria-expanded', 'false');
  if (mobile) {
    launcher.className = 'floatingKeys';
    viewer.append(launcher);
  } else {
    document.getElementById('toolbar').insertBefore(launcher, document.getElementById('sound'));
  }
  const dialog = node('dialog');
  dialog.id = 'remoteKeys';
  dialog.setAttribute('aria-labelledby', 'remoteKeysTitle');
  viewer.append(dialog);
  let prefix = mobile ? 'F8' : 'off';
  try {
    const saved = localStorage.getItem(pref);
    if (prefixes.includes(saved)) prefix = saved;
  } catch {}
  onPrefix?.(prefix);
  const ko = () => getLanguage() === 'ko';
  const label = (a, b) => ko() ? a : b;
  let owner = null;
  let custom;
  const swallowed = new Set();
  function available() {
    return !document.hidden && connection.hidden && !panel?.open && current();
  }
  function close(focus = true) {
    owner = null;
    if (dialog.open) dialog.close();
    launcher.setAttribute('aria-expanded', 'false');
    if (focus && available()) stage.focus({ preventScroll: true });
  }
  function run(codes) {
    const ok = owner && owner === available() && dialog.open;
    close();
    if (!ok || !input.shortcut(codes)) {
      notify(label('연결과 키 상태를 확인한 뒤 다시 시도하세요.', 'Check the connection and release held keys.'));
    }
  }
  function build() {
    dialog.replaceChildren();
    const device = platform();
    const name = platformName(device);
    const head = node('div', '', 'rkHead');
    const title = node('strong', label('원격 ' + name + ' 단축키', 'Remote ' + name + ' shortcuts'));
    title.id = 'remoteKeysTitle';
    const dismiss = node('button', '×', 'rkClose');
    dismiss.setAttribute('aria-label', label('닫기', 'Close'));
    dismiss.onclick = () => close();
    head.append(title, dismiss);
    const hint = node('p', prefix === 'off'
      ? label('버튼을 누르면 원격 컴퓨터에서 실행됩니다.', 'Tap to run remotely.')
      : label(prefix + ' 키를 놓고 아래 표시된 키를 누르세요.', 'Release ' + prefix + ', then press a marked key.'), 'rkHint');
    const grid = node('div', '', 'rkGrid');
    for (const [alias, kr, en, chord, codes] of actionsFor(device)) {
      const button = node('button');
      button.dataset.alias = alias;
      const caption = node('span', ko() ? kr : en);
      button.append(caption, node('small', chord));
      if (prefix !== 'off') button.append(node('kbd', alias));
      button.onclick = () => run(codes);
      grid.append(button);
    }
    if (device === 'linux') {
      hint.textContent += label(' 캡처 조합은 데스크톱 설정에 따라 달라집니다.', ' Capture keys depend on desktop settings.');
    }
    custom = node('details');
    const summary = node('summary', label('직접 조합', 'Custom shortcut'));
    const mods = node('div', '', 'rkMods');
    const selected = new Set();
    for (const [code, name] of modifiers) {
      const button = node('button', device === 'macos' ? name :
        code === 'MetaLeft' ? (device === 'windows' ? 'Win' : 'Super') : name.split(' ').pop());
      button.setAttribute('aria-pressed', 'false');
      button.onclick = () => {
        if (selected.has(code)) selected.delete(code);
        else selected.add(code);
        button.setAttribute('aria-pressed', String(selected.has(code)));
      };
      mods.append(button);
    }
    const key = node('select');
    key.setAttribute('aria-label', label('키 선택', 'Key'));
    for (const code of otherKeys) key.add(new Option(code.replace(/^(Key|Digit)/, ''), code));
    const send = node('button', label('키 보내기', 'Send keys'));
    send.onclick = () => run([...selected, key.value]);
    const row = node('div', '', 'rkRow');
    row.append(key, send);
    custom.append(summary, mods, row);
    const settings = node('label', label('단축키 메뉴 열기', 'Open shortcuts with'), 'rkRow');
    const select = node('select');
    select.id = 'remotePrefix';
    for (const code of prefixes) select.add(new Option(code === 'off' ? label('버튼만', 'Button only') : code, code));
    select.value = prefix;
    select.onchange = () => {
      prefix = select.value;
      try { localStorage.setItem(pref, prefix); } catch {}
      onPrefix?.(prefix);
      build();
      dialog.querySelector('.rkClose').focus({ preventScroll: true });
    };
    settings.append(select);
    dialog.append(head, hint, grid);
    if (transfer && device !== 'android') {
      const row = node('div', '', 'rkRow rkTransfer');
      const upload = node('button', label('파일 보내기', 'Send files'));
      const copy = node('button', label('복사', 'Copy'));
      const paste = node('button', label('붙여넣기', 'Paste'));
      const apply = (action) => {
        const session = available();
        const valid = owner && owner === session && device === platform();
        close();
        if (valid) action(session);
      };
      const mod = device === 'macos' ? 'MetaLeft' : 'ControlLeft';
      upload.onclick = () => apply(session => transfer.pickFiles(session));
      copy.onclick = () => apply(() => input.keyCombo(mod, 'KeyC'));
      paste.onclick = () => apply(() => input.keyCombo(mod, 'KeyV'));
      row.append(upload, copy, paste);
      dialog.append(row);
    }
    if (device === 'android') {
      dialog.append(node('p', label('원격 화면의 키보드를 눌러 글자를 입력하세요.', 'Use the keyboard on the shared screen.'), 'rkHint'));
    } else dialog.append(custom);
    dialog.append(settings);
    if (prefix !== 'off') {
      dialog.append(node('p', label(prefix + ' 키를 두 번 누르면 원래 키가 전달됩니다.',
        'Press ' + prefix + ' twice to send the key remotely.'), 'rkFoot'));
    }
  }
  function open() {
    const active = available();
    if (!active || dialog.open) return false;
    owner = active;
    build();
    dialog.showModal();
    launcher.setAttribute('aria-expanded', 'true');
    return true;
  }
  function sync() {
    launcher.textContent = platform() === 'macos' ? '⌘' : '⌨';
    launcher.hidden = !connection.hidden;
    if (!connection.hidden) swallowed.clear();
    launcher.title = label('원격 컴퓨터 단축키', 'Remote shortcuts');
    launcher.setAttribute('aria-label', launcher.title);
    if (owner && owner !== available()) close(false);
  }
  sync();
  onLanguageChange(sync);
  new MutationObserver(sync).observe(connection, { attributes: true, attributeFilter: ['hidden'] });
  function requestMenu() {
    if (!open()) notify(label('원격 화면이 연결되면 사용할 수 있습니다.', 'Wait for the remote screen to connect.'));
  }
  launcher.onclick = requestMenu;
  dialog.addEventListener('cancel', (event) => { event.preventDefault(); close(); });
  dialog.addEventListener('click', (event) => {
    if (event.target !== dialog) return;
    const r = dialog.getBoundingClientRect();
    if (event.clientX < r.left || event.clientX > r.right || event.clientY < r.top || event.clientY > r.bottom) close();
  });

  function consume(event) {
    event.preventDefault();
    event.stopImmediatePropagation();
  }
  function keyEvent(event) {
    const code = menuCode(event);
    if (swallowed.has(code)) {
      consume(event);
      if (event.type === 'keyup') swallowed.delete(code);
      return;
    }
    if (event.type !== 'keydown' || event.defaultPrevented || event.repeat || event.isComposing ||
        event.ctrlKey || event.altKey || event.metaKey || event.shiftKey || prefix === 'off') return;
    if (dialog.open) {
      if (custom.open || event.target.tagName === 'SELECT') return;
      const match = aliasFor(event, platform());
      if (!match && code !== prefix) return;
      consume(event);
      swallowed.add(code);
      run(match ? match[4] : [prefix]);
    } else if (code === prefix && connection.hidden && !panel?.open && !document.hidden &&
               [stage, document.body, document.documentElement].includes(event.target) &&
               [stage, document.body, document.documentElement].includes(document.activeElement)) {
      // Video, input and playback can become ready on different turns, notably
      // in WebKit. Never leak a configured menu key to a not-yet-ready peer.
      consume(event);
      swallowed.add(code);
      requestMenu();
    }
  }
  window.addEventListener('keydown', keyEvent, true);
  window.addEventListener('keyup', keyEvent, true);
  function deactivate() {
    swallowed.clear();
    if (dialog.open) close(false);
  }
  window.addEventListener('blur', deactivate);
  document.addEventListener('visibilitychange', () => { if (document.hidden) deactivate(); });
}
