import { damp } from '../experience/motion.js';
import { paintScreens, updateTransfer } from './art.js';
import { composition, selectedLayout } from './sequence.js';

import { artworkTier } from './density.js';
import { compositor } from './fallback.js';

export function createStage(node,state,schedule,onReady) {
  let width=node.clientWidth, height=node.clientHeight;
  let tier=artworkTier(width,height,devicePixelRatio);
  let screens=paintScreens(state.en,state.share,tier);
  let lang=state.en,share=state.share;
  let renderer,rasterTimer,ready=false,frames=-5,elapsed=0;
  const rig={
    orbitX:0,orbitY:0,layers:Number(state.layers),
    stand:Number(state.cast!=='tablet'),
    layout:selectedLayout(state).map(rect=>[...rect]),
  };

  function interpolate(dt) {
    let moving=false;
    function follow(from,to) {
      const next=state.reduced ? to : damp(from,to,dt,13);
      if (Math.abs(next-to)<.001) return to;
      moving=true;
      return next;
    }
    rig.orbitX=follow(rig.orbitX,state.inspecting ? state.orbitX : 0);
    rig.orbitY=follow(rig.orbitY,state.inspecting ? state.orbitY : 0);
    rig.stand=follow(rig.stand,Number(state.cast!=='tablet'));
    rig.layers=follow(rig.layers,Number(state.layers));
    const layout=selectedLayout(state);
    rig.layout.forEach((rect,i)=>{
      rect.forEach((value,j)=>{rect[j]=follow(value,layout[i][j]);});
    });
    return moving;
  }


  // Give the GPU one chance to recover with fewer pixels. A consistently
  // slow software GL context can switch in place without resetting the shot.
  function checkBudget(dt,moving) {
    if (!renderer.reduce) return;
    if (!moving||state.reduced) {
      renderer.recover();
      frames=-3;
      elapsed=0;
      return;
    }
    if (++frames<=0) return;
    elapsed+=dt;
    if (frames<14) return;
    const mean=elapsed/frames;
    frames=-2;
    elapsed=0;
    if (mean>.0215 && !renderer.reduce() && mean>.043) flatten();
  }
  function render(dt,moving) {
    if (document.hidden || !renderer || !width || !height) return false;
    checkBudget(dt,state.playing||moving);
    if (lang!==state.en) {
      lang=state.en;
      share=state.share;
      screens=paintScreens(lang,share,tier);
      renderer.refresh(screens);
    } else if (share!==state.share) {
      share=state.share;
      updateTransfer(screens.transfer,lang,share);
      renderer.refresh(screens,['transfer']);
    }
    const animating=interpolate(dt);
    renderer.render(state,composition(state,rig));
    return animating;
  }
  function resize(w,h) {
    width=w; height=h;
    if (width && height) renderer?.resize(width,height);
    clearTimeout(rasterTimer);
    const next=artworkTier(w,h,devicePixelRatio);
    if (tier!==next) {
      // Let zoom/resize settle before rebuilding the vector source maps.
      rasterTimer=setTimeout(()=>{
        tier=next;
        screens=paintScreens(lang,share,tier);
        renderer?.refresh(screens);
        schedule();
      },180);
    }
    schedule();
  }
  function mount(el,engine,type) {
    renderer=engine;
    renderer.resize(width,height);
    node.replaceChildren(el);
    node.dataset.renderer=type;
    schedule();
    if (!ready) {
      ready=true;
      onReady();
    }
  }
  function flatten() {
    if (node.dataset.renderer==='css') return;
    renderer?.dispose?.();
    const group=document.createElement('div');
    group.className='compositor';
    mount(group,compositor(group,screens),'css');
  }
  async function openStudio() {
    try {
      const el=document.createElement('canvas');
      const gl=el.getContext('webgl2',{antialias:false,alpha:true,powerPreference:'low-power'});
      if (!gl || gl.isContextLost()) return flatten();
      const {makeRenderer}=await import('./hardware.js');
      if (gl.isContextLost()) return flatten();
      const engine=makeRenderer(el,gl,screens);
      el.addEventListener('webglcontextlost',flatten,{once:true});
      mount(el,engine,'webgl');
    } catch(error) {
      console.warn('OpalDesk: switching to the CSS compositor.',error);
      flatten();
    }
  }
  openStudio();
  return {resize,render};
}
