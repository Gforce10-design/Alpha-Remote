import { getLanguage } from './i18n.js';

// Logical dimensions describe the actual viewer window. Do not substitute the
// phone's built-in panel dimensions while DeX is driving a monitor.
export function viewerArea(win = window, stage = document.getElementById('stage')) {
  const rect = stage?.getBoundingClientRect?.();
  const width = Math.max(1, Math.round(rect?.width || win.innerWidth || 1));
  const height = Math.max(1, Math.round(rect?.height || win.innerHeight || 1));
  return { width, height, density: Math.max(1, Number(win.devicePixelRatio) || 1) };
}

export function recommendedSize(view, platform, bigText = false) {
  const windows = platform === 'windows';
  const hiDPI = !windows && view.density >= 1.5;
  const factor = (windows ? Math.min(view.density, 2) : 1) * (bigText ? 0.8 : 1);
  const minScale = Math.max(640 / view.width, 600 / view.height);
  const maxScale = (hiDPI ? 1920 : 3840) / Math.max(view.width, view.height);
  const scale = Math.max(minScale, Math.min(factor, maxScale));
  const even = n => Math.round(n * scale / 2) * 2;
  return { width: Math.min(4096, even(view.width)), height: Math.min(4096, even(view.height)), hiDPI };
}

export function rankedModes(modes, view, platform) {
  const goal = recommendedSize(view,platform);
  const seen = new Set();
  return (modes || []).map(m => Array.isArray(m)
    ? {width:m[0],height:m[1],hiDPI:m[2] === 2}
    : {width:m.width,height:m.height,hiDPI:false}).filter(m => {
      const key = [m.width,m.height,m.hiDPI].join('-');
      if (!(m.width > 0 && m.height > 0) || seen.has(key)) return false;
      seen.add(key);
      return true;
    }).map(m => {
      const aspect = Math.abs(Math.log(m.width * view.height / (m.height * view.width)));
      const distance = Math.abs(Math.log(m.width * m.height / (goal.width * goal.height)));
      return {...m, score: 5*aspect + distance + (m.hiDPI !== goal.hiDPI ? 0.35 : 0)};
    }).sort((a,b) => a.score - b.score);
}

export function sizeMismatch(view, display) {
  if (!display?.height || !display?.width) return false;
  return Math.abs(Math.log(display.width * view.height / (display.height * view.width))) > 0.1;
}

const sizeText = m => m.width + ' × ' + m.height + (m.hiDPI ? '  2×' : '');
const lang = (ko,en) => getLanguage()==='ko' ? ko : en;
export function resolutionPicker(content, {display, platform, canCreate, apply, signal}) {
  const group = document.createElement('section');
  group.className = 'alphaResolution';
  const note = document.createElement('div');
  note.className = 'sub';
  const options = document.createElement('select');
  options.setAttribute('aria-label',lang('추천 해상도','Recommended resolution'));
  const button = document.createElement('button');
  button.type = 'button';
  const detail = document.createElement('p');
  detail.className = 'sub';
  group.append(note,options,detail,button);
  content.append(group);
  let choices = [];
  function describe() {
    const selected = choices[Number(options.value)];
    if (!selected) return;
    const d = display();
    const current = !selected.create && selected.width === (platform === 'windows' ? d.pixelWidth : d.width) &&
        selected.height === (platform === 'windows' ? d.pixelHeight : d.height) &&
        (platform === 'windows' || (d.pixelWidth / d.width >= 1.5) === selected.hiDPI);
    button.disabled = current;
    button.textContent = current ? lang('지금 사용 중','Current') : selected.create ?
      lang('이 기기용 가상 화면 열기','Open a virtual display') : lang('선택한 해상도 적용','Apply resolution');
    detail.textContent = selected.create ? lang('원래 모니터는 그대로 두고 새 바탕화면을 만듭니다.','Adds a desktop without resizing the physical monitor.') :
        d.isVirtual ? lang('가상 화면의 크기만 변경합니다.','Changes only this virtual display.') :
        lang('공유 중인 모니터도 함께 바뀝니다. 아래에서 복원할 수 있습니다.', 'Also resizes the host monitor. Use Restore to undo.');
  }
  function refresh() {
    if (signal.aborted) return;
    const d = display();
    if (!d) return;
    const area = viewerArea();
    const target = recommendedSize(area,platform);
    const modes = rankedModes(d.modes,area,platform);
    choices = [];
    const add = (m, description, create=false) => {
      if (choices.some(v => v.width===m.width && v.height===m.height && v.hiDPI===m.hiDPI && !!v.create===create)) return;
      choices.push({width:m.width,height:m.height,hiDPI:m.hiDPI,description,create});
    };
    if (d.isVirtual && platform !== 'windows') {
      add(target,lang('창에 맞춤','Match window'));
      add(recommendedSize(area,platform,true),lang('글자 크게','Larger text'));
    } else {
      const physical = modes[0];
      const allowVirtual = canCreate && platform === 'macos' && !d.isVirtual;
      if (allowVirtual && sizeMismatch(area,physical || d)) add(target,lang('가상 화면','Virtual display'),true);
      for (const m of modes) add(m,lang('모니터','Monitor'));
      if (allowVirtual) add(target,lang('가상 화면','Virtual display'),true);
    }
    group.hidden = choices.length === 0;
    note.textContent = lang('현재 창 ','Window ') + sizeText(area) + ' · ' +
        lang('화면 배율 ','Density ') + Number(area.density.toFixed(2)) + '×';
    options.replaceChildren(...choices.map((entry,index) =>
      new Option((index === 0 ? lang('추천 · ','Recommended · ') : '') + sizeText(entry) + ' · ' + entry.description,String(index))));
    describe();
  }
  options.onchange = describe;
  button.onclick = () => {
    const selected = choices[Number(options.value)];
    if (!selected || signal.aborted || button.disabled) return;
    const { width, height, hiDPI, create } = selected;
    apply(platform === 'windows' ? {width,height} : {width,height,hiDPI},create);
  };
  window.addEventListener('resize',refresh,{signal});
  document.addEventListener('fullscreenchange',refresh,{signal});
  refresh();
  return refresh;
}
