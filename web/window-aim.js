import { getLanguage, onLanguageChange } from './i18n.js';
import { createPopupGesture } from './popup-control.js';

const clamp = v => Math.max(0, Math.min(1, v));
const position = (p, f) => ({ x: (p.clientX - f.left) / f.width, y: (p.clientY - f.top) / f.height });
const inside = p => p.x >= 0 && p.x <= 1 && p.y >= 0 && p.y <= 1;
// Give a second finger time to initiate a pinch, without waiting for movement.
export const HOLD_START_MS = 220;

// Selection is local. The second contact can drag immediately or hold the
// selected spot before moving. A brief second tap simply repositions the aim.
export function createWindowAim({ frame, send, update, available }) {
  let phase = 'off', anchor = null, origin = null, layout = null, point = null, dim = null;
  let holdTimer;
  const valid = () => {
    const f = frame();
    return available() && f && f.width > 1 && f.height > 1 &&
      (!layout || ['width', 'height', 'left', 'top'].every(k => f[k] === layout[k]));
  };
  const draw = () => update(phase, point, dim);
  function cancel(release = true) {
    clearTimeout(holdTimer);
    if (phase === 'off') return;
    const dragging = phase === 'dragging';
    const last = point;
    phase = 'off';
    origin = anchor = point = layout = dim = null;
    if (dragging && release) send('up', last);
    draw();
  }
  function toggle() {
    if (phase !== 'off') { cancel(); return; }
    if (!valid()) return;
    phase = 'aim';
    draw();
  }
  function start(touches) {
    if (phase === 'off') return false;
    if (!valid() || touches.length !== 1 || origin) { cancel(); return true; }
    const f=frame();
    layout = { left:f.left, top:f.top, width:f.width, height:f.height };
    const p = position(touches[0], layout);
    if (phase === 'aim' && !inside(p)) return true;
    origin = { ...p, clientX:touches[0].clientX, clientY:touches[0].clientY };
    dim = touches[0];
    if (phase === 'aim') { anchor = point = p; phase = 'placing'; }
    else if (phase === 'armed') {
      const contact = origin;
      holdTimer = setTimeout(() => {
        if (phase !== 'armed' || origin !== contact) return;
        if (!valid()) { cancel(); return; }
        phase = 'dragging';
        send('down', anchor);
        draw();
      }, HOLD_START_MS);
    }
    draw();
    return true;
  }
  function move(touches) {
    if (phase === 'off') return false;
    if (!valid() || touches.length !== 1) { cancel(); return true; }
    if (!origin) return true;
    const dx = (touches[0].clientX-origin.clientX)/layout.width;
    const dy = (touches[0].clientY-origin.clientY)/layout.height;
    dim = touches[0];
    if (phase === 'armed') {
      if (Math.hypot(dx * layout.width, dy * layout.height) < 3) return true;
      clearTimeout(holdTimer);
      phase = 'dragging';
      send('down', anchor);
    }
    const gain = phase === 'placing' ? .25 : 1;
    point = { x: clamp(anchor.x + dx * gain), y: clamp(anchor.y + dy * gain) };
    if (phase === 'dragging') send('move', point);
    draw();
    return true;
  }
  function end(touches, changed) {
    clearTimeout(holdTimer);
    if (phase === 'off') return false;
    if (!touches.length && changed?.length===1 && origin && valid() &&
        (phase==='placing' || phase==='dragging') &&
        (dim.clientX!==changed[0].clientX || dim.clientY!==changed[0].clientY)) {
      move(changed);
    }
    if (touches.length || !valid() || phase === 'dragging') { cancel(); return true; }
    if (!origin) return true;
    if (phase === 'armed' && inside(origin)) point = {x:origin.x,y:origin.y};
    anchor = point;
    origin = null;
    phase = 'armed';
    draw();
    return true;
  }
  function tap() {
    if (phase !== 'armed' || origin) return;
    if (!valid()) {cancel();return;}
    send('down', anchor);
    send('up', anchor);
    cancel(false);
  }
  return { start, move, end, cancel, toggle, tap, phase: () => phase };
}

export function installWindowAim({ stage, zoom, getHost, send, home, enabled, pressed, sendWindow }) {
  const $ = id => document.getElementById(id);
  const toggle = $('aimToggle'), click = $('aimClick'), marker = $('aimMarker');
  const lens = $('aimLens'), hint = $('aimHint'), video = $('screen');
  const warning = $('touchNotice'), connection = $('connection'), receipt = $('pressNotice');
  if (!toggle || !click || !marker || !lens || !hint || !video || !warning || !connection) return null;
  const label = (ko,en) => getLanguage() === 'ko' ? ko : en;
  const available = () => !!(getHost?.()?.platform === 'android' &&
    !getHost().viewOnly && connection.hidden && !document.hidden &&
    !$('remoteKeys')?.open && !$('panel')?.open && video.videoWidth && video.videoHeight);
  let drawID=0, latest=null, timer=0;
  function paint() {
    drawID=0;
    if (!latest || !available()) return;
    const {x,y} = latest, f=zoom.frame;
    if (!f) return;
    const ctx = lens.getContext('2d', {alpha:false});
    if (!ctx) return;
    const w=lens.width, h=lens.height;
    const sw=video.videoWidth * lens.clientWidth/(f.width*4);
    const sh=video.videoHeight * lens.clientHeight/(f.height*4);
    ctx.fillStyle='#101924';ctx.fillRect(0,0,w,h);
    try {
      ctx.drawImage(video,x*video.videoWidth-sw/2,y*video.videoHeight-sh/2,sw,sh,0,0,w,h);
    } catch { /* The live track can end while a frame is being drawn. */ }
    for (const size of [6,2]) {
      ctx.strokeStyle=size===6?'#08222f':'#63ffe1';ctx.lineWidth=size;
      ctx.beginPath();
      for (const sign of [-1,1]) {
        ctx.moveTo(w/2+6*sign,h/2);ctx.lineTo(w/2+30*sign,h/2);
        ctx.moveTo(w/2,h/2+6*sign);ctx.lineTo(w/2,h/2+30*sign);
      }
      ctx.stroke();
    }
  }
  function update(phase, p, finger) {
    const active=phase!=='off';
    toggle.textContent=active ? label('취소','Cancel') : label('정밀 조작','Precision');
    toggle.setAttribute('aria-pressed',String(active));
    document.body.classList.toggle('window-aiming',active);
    click.textContent=label('한 번 탭','Tap');
    click.hidden=phase!=='armed';
    hint.hidden=!active;
    hint.textContent=phase==='armed' ? label('② 빈 곳에서 끌어 보세요. 길게 누를 때는 1초 뒤에 움직이세요.','② Drag anywhere. Hold for 1 second first to long-press.') :
      phase==='dragging' ? label('누르는 중 · 움직인 뒤 손을 떼세요','Holding · move and lift to release') :
      label('① 창 윗부분이나 모서리를 짚고 손을 떼세요','① Aim at a title bar or corner, then lift');
    marker.hidden=lens.hidden=!p;
    latest=p;
    if (!p) {
      if (drawID) cancelAnimationFrame(drawID);
      drawID=0;
      lens.width=288; // clear the temporary zoomed region even if the page remains open
      return;
    }
    const f=zoom.frame;
    const x=f.left+f.width*p.x, y=f.top+f.height*p.y;
    marker.style.left=x+'px';marker.style.top=y+'px';
    // Keep the preview opposite the touching finger and the selected edge.
    const side=(finger?.clientX ?? x)<window.innerWidth/2;
    lens.style.left=side ? 'auto':'max(10px,env(safe-area-inset-left))';
    lens.style.right=side ? 'max(10px,env(safe-area-inset-right))':'auto';
    lens.style.top=(finger?.clientY ?? y)<window.innerHeight*.45 ? '52%' : 'max(55px,env(safe-area-inset-top))';
    if (!drawID) drawID=requestAnimationFrame(paint);
  }
  const aim=createWindowAim({ frame:()=>zoom.frame, send, update, available });
  let receiptTimer=0;
  const hideReceipt=()=>{clearTimeout(receiptTimer);if (receipt) receipt.hidden=true;};
  const dismiss=()=>{ clearTimeout(timer);warning.hidden=true;hideReceipt(); };
  function action(button,fn) {
    button.addEventListener('pointerdown',e=>{e.preventDefault();e.stopPropagation()});
    button.addEventListener('mousedown',e=>e.preventDefault());
    button.addEventListener('click',e=>{
      e.preventDefault();e.stopPropagation();dismiss();
      stage.focus({preventScroll:true});
      fn();
    });
  }
  action(toggle,aim.toggle);
  action(click,aim.tap);
  const popupToggle=$('popupToggle'), move=$('popupMove'), size=$('popupSize');
  const popupHint=$('popupHint'), arrow=$('popupArrow');
  let awaiting=false, finishTimer=0;
  function renderPopup(mode,start,point) {
    const active=!!mode;
    document.body.classList.toggle('moving-popup',active);
    popupToggle.textContent=active?label('취소','Cancel'):label('창 조작','Window');
    popupToggle.setAttribute('aria-pressed',String(active));
    move.textContent=label('이동','Move');
    size.textContent=label('크기','Size');
    move.hidden=size.hidden=popupHint.hidden=!active;
    move.setAttribute('aria-pressed',String(mode==='move'));
    size.setAttribute('aria-pressed',String(mode==='resize'));
    popupHint.textContent=mode==='move'
      ? label('창 이동 · 화면 어디서나 원하는 방향으로 밀고 떼세요','Move · swipe anywhere and release')
      : label('창 크기 · 오른쪽 아래로 키우고 왼쪽 위로 줄이세요','Size · drag ↘ to enlarge or ↖ to shrink');
    arrow.hidden=!(active && start && point && start!==point);
    if(!arrow.hidden) {
      const dx=point.x-start.x,dy=point.y-start.y;
      arrow.style.left=start.x+'px';
      arrow.style.top=start.y+'px';
      arrow.style.width=Math.hypot(dx,dy)+'px';
      arrow.style.transform='rotate('+Math.atan2(dy,dx)+'rad)';
    }
  }
  function showResult(text,duration) {
    hideReceipt();
    receipt.textContent=text;receipt.hidden=false;
    receiptTimer=setTimeout(hideReceipt,duration);
  }
  const canAdjust=()=>available() && getHost().popupControl===true && !pressed?.() && !awaiting;
  const popup=createPopupGesture({
    frame:()=>zoom.frame, available:canAdjust,
    emit(event){
      sendWindow(event);
      if(event.type==='window-begin')return;
      awaiting=true;
      showResult(label('창 조절 중…','Adjusting window…'),4600);
      finishTimer=setTimeout(()=>{
        awaiting=false;
        showResult(label('창이 바뀌었는지 확인해 주세요.','Check the window position.'),3000);
      },4500);
    },
    redraw:renderPopup
  });
  action(popupToggle,()=>{
    if(popup.mode()){popup.reset();return;}
    if(!canAdjust())return;
    aim.cancel();popup.choose('move');
  });
  action(move,()=>popup.choose('move'));
  action(size,()=>popup.choose('resize'));
  renderPopup(null);
  function clearPopup(){
    clearTimeout(finishTimer);awaiting=false;popup.reset();
  }
  const homeButton=$('touchHome'), close=$('touchNoticeClose');
  action(close,dismiss);
  action(homeButton,()=>{if (available()) home();});
  window.addEventListener('alpha-touch-notice',e=>{
    if (!available()) return;
    if(typeof e.detail==='string' && e.detail.startsWith('alpha-window-')) {
      const message={
        'alpha-window-finished':label('창 조절 완료','Window adjusted'),
        'alpha-window-unavailable':label('대상 기기에서 일반 앱을 팝업으로 열고 창 구분 권한을 확인하세요.','Open a popup and enable window detection on the host.'),
        'alpha-window-unchanged':label('창이 움직이지 않았습니다. 앱의 창 크기 제한을 확인하세요.','No change. Check the window size limits.'),
        'alpha-window-interrupted':label('창 상태가 달라져 중단했습니다. 위치를 확인하세요.','Window changed. Check its position before retrying.'),
      }[e.detail];
      if(message){clearPopup();showResult(message,e.detail==='alpha-window-finished'?1600:4300);}
      return;
    }
    if (e.detail==='alpha-touch-held') {
      if (!receipt || !pressed?.()) return;
      // Acknowledge the delivered contact, not a successful OS window grab.
      dismiss();
      receipt.textContent=label('누름 전달됨 · 잡히면 끌어 보세요','Touch received · drag once the app responds');
      receipt.hidden=false;
      receiptTimer=setTimeout(hideReceipt,1600);
      return;
    }
    const copy={
      'alpha-touch-blocked':label('현재 창은 입력이 제한됩니다. 홈에서 앱을 다시 열어 주세요.','Input is restricted here. Reopen the app from Home.'),
      'alpha-share-front':label('공유 창 바깥을 탭하면 창이 내려갑니다.','Tap outside the sharing window to lower it.'),
      'alpha-drag-interrupted':label('끌기가 취소됐습니다. 다시 잡아 주세요.','Drag cancelled. Grab the window again.'),
    }[e.detail];
    if (typeof copy!=='string') return;
    aim.cancel();dismiss();$('touchNoticeText').textContent=copy;
    homeButton.textContent=label('홈으로','Home');
    close.setAttribute('aria-label',label('닫기','Close'));
    warning.hidden=false;
    timer=setTimeout(dismiss,6500);
  });
  const reset=()=>{aim.cancel();clearPopup();dismiss();};
  const onResize=()=>{if (aim.phase()!=='aim') reset();};
  window.addEventListener('resize',onResize);
  video.addEventListener('resize',onResize);
  window.addEventListener('mouseup',hideReceipt);
  window.addEventListener('blur',reset);
  document.addEventListener('visibilitychange',()=>{if(document.hidden) reset();});
  onLanguageChange(()=>{ if (aim.phase()==='off') update('off',null);renderPopup(popup.mode()); });
  update('off',null);
  return {
    handle(kind,event) {
      if(enabled && (popup.mode() || awaiting)) {
        if(event.cancelable)event.preventDefault();
        if(!awaiting){
          if(kind==='cancel')popup.reset();
          else popup[kind](event.targetTouches,event.changedTouches);
        }
        return true;
      }
      if (kind==='end' || kind==='cancel' || kind==='start') hideReceipt();
      if (!enabled || aim.phase()==='off') return false;
      if (event.cancelable) event.preventDefault();
      if (kind==='cancel') aim.cancel();
      else aim[kind](event.targetTouches,event.changedTouches);
      return true;
    },
    reset(){aim.cancel(false);clearPopup();dismiss();}
  };
}
