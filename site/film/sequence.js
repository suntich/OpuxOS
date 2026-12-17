import { clamp, ease, mix } from '../experience/motion.js';
import { framing } from './timeline.js';

// Fixed coordinates belong to the texture's 1440×900 artboard. The same
// layout drives the real 3D windows and the flat accessibility fallback.
const layouts = {
  desktop:[[481,419,820,527],[1102,324,466,474],[1049,610,461,355]],
  stage:[[838,420,1057,694],[145,281,215,222],[145,523,215,169]],
  split:[[480,419,932,707],[1198,262,452,391],[1198,618,452,304]],
  app:[[720,423,1066,700],[720,423,0,0],[720,423,0,0]],
};
const apps = ['gallery','files','music'];
const blend = (a,b,k) => a.map((v,i)=>mix(v,b[i],k));
const weights = (t,index) => clamp(1-Math.abs(t-index));

// A continuous shot list: the Android phone opens up into its workspace,
// then moves across to drive a display and finally becomes its companion.
const takes=[
  [7.35,4.5,-.35,.14,-.033, .43,.05],
  [6.84,4.20,.05,.08,0,0,0],
  [7.56,4.47,.28,.04,.027,-.59,.30],
  [7.86,4.45,-.23,.07,-.018,.59,.03],
];
const handsets=[
  [-2.54,-.053,.68,-.12,-.06,.04,1.05],
  [-2.85,-.48,.42,-.52,-.04,.21,0],
  [2.47,-.32,.67,.08,-.09,-.07,1.01],
  [-2.49,-.16,.70,-.05,.01,.01,1.15],
];

function sample(values,t) {
  const i=Math.floor(t);
  return blend(values[i],values[Math.min(i+1,values.length-1)],t-i);
}

export function selectedLayout(state) {
  const { active }=state.frame;
  if (active===1) return layouts[state.mode];
  if (active===2 && state.cast==='app') return layouts.app;
  return layouts.desktop;
}

export function composition(state,rig) {
  const { t,crossing,seconds }=state.frame;
  const box=framing(state.frames,state.frame);
  const [width,height,yaw,pitch,roll,x,y]=sample(takes,t);
  const time=state.reduced?0:seconds;
  const unfold=state.reduced?0:1-ease(seconds/2.36);
  const float=weights(t,1)*rig.layers + weights(t,0)*(state.reduced?0:1-ease((seconds-1.7)/2.7));
  const cast=weights(t,2);
  const stand=cast*rig.stand;
  const link=weights(t,3);
  const showPhone=weights(t,0)+cast+link;
  const track=state.reduced?0:Math.cos(time*.98);
  const sway=Math.sin(time*1.31);
  const phone=sample(handsets,t);
  phone[0]=mix(phone[0]+track*.11,-.17,unfold);
  phone[1]=mix(phone[1]+sway*.108,0,unfold);
  phone[2]+=unfold*.4;
  phone[3]+=sway*.1-.28*unfold;
  phone[5]+=unfold*.11;
  phone[6]=mix(phone[6],1.19,unfold);
  const bodyScale=1-.68*unfold;
  const windows=rig.layout.map(([u,v,w,h],i)=>{
    const deployed=1-ease(link);
    const pop=ease((1-unfold-i*.048)/.60);
    const bounce=float*Math.sin(i*1.52+time*2.02);
    const lateral=float*[-.74,.78,.79][i];
    return {
      key:apps[i],
      x:(u-720)/300 + lateral,
      y:(450-v)/300+float*[.34,.19,.035][i]+.05*bounce,
      z:.044+.035*i+float*[.42,.78,1.1][i]+.065*bounce,
      turn:float*[.27,-.19,-.25][i]+.04*bounce,
      bank:float*[.035,-.03,.039][i]+.045*bounce,
      w:w/300*deployed*pop,h:h/300*deployed*pop,
    };
  });
  const transfer=state.reduced ? .45 : ease((seconds-18.5)/5.8);
  const rise=Math.sin(transfer*Math.PI);
  const cinematic=1+.094*crossing+.035*sway+.15*unfold;
  const scale=Math.min(box.width/width,box.height/height)*cinematic;
  return {
    box,scale,windows,phone,stand,clock:time,
    yaw:yaw+.14*track+.23*crossing+.84*unfold+rig.orbitX,
    pitch:pitch+.058*sway+.08*crossing+rig.orbitY,
    roll:roll+.022*sway+.10*unfold,
    tablet:[mix(x,.78,unfold),y+.053*track-.28*(cast-stand),-.27*float-.8*unfold],
    bodyScale, turn:.62*unfold, card:[mix(-1.17,1.17,transfer),-.82-.29*rise,1.31,ease(link)],
    connection:showPhone*(1-unfold),
    castConnection:link>.52,
  };
}
