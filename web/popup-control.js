// A swipe expresses a relative change. No window ID, title or screen
// coordinates leave the host. A separate begin pins the host's own target.
export function createPopupGesture({frame, available, emit, redraw}) {
  let mode=null, start=null, point=null, view=null;
  function reset() {
    mode=start=point=view=null;
    redraw(null,null,null);
  }
  function choose(next) {
    if (!available() || !['move','resize'].includes(next) || start) { reset();return; }
    mode=next;redraw(mode,null,null);
  }
  function valid() {
    const f=frame();
    return !!(available() && f && f.width>1 && f.height>1 &&
      (!view || ['width','height','left','top'].every(k=>view[k]===f[k])));
  }
  function begin(touches) {
    if(!mode)return;
    if(!valid() || touches.length!==1 || start){reset();return;}
    const f=frame();
    view={width:f.width,height:f.height,left:f.left,top:f.top};
    point=start={x:touches[0].clientX,y:touches[0].clientY};
    emit({type:'window-begin'});
    redraw(mode,start,point);
  }
  function move(touches) {
    if(!mode || !start)return;
    if(!valid() || touches.length!==1){reset();return;}
    point={x:touches[0].clientX,y:touches[0].clientY};
    redraw(mode,start,point);
  }
  function end(touches,changed) {
    if(!mode || !start)return;
    if(!valid() || touches.length){reset();return;}
    if(changed?.length===1)move(changed);
    if(!point)return;
    const sx=point.x-start.x, sy=point.y-start.y;
    const delta=(v,size)=>Math.max(-.75,Math.min(.75,v/size));
    if(Number.isFinite(sx) && Number.isFinite(sy) && Math.hypot(sx,sy)>=8){
      const dx=Math.abs(sx)<Math.abs(sy)*.12 ? 0 : delta(sx,view.width);
      const dy=Math.abs(sy)<Math.abs(sx)*.12 ? 0 : delta(sy,view.height);
      emit({type:'window-'+mode,dx,dy});
    }
    reset();
  }
  return {choose,start:begin,move,end,reset,mode:()=>mode};
}
