import { LANG_KEY, THEME_KEY } from '../experience/scene_data.js';
import { clamp } from '../experience/motion.js';
import { CUES, DURATION, LENGTHS, frameAt, remap, timecode } from './timeline.js';
import { createScore } from './score.js';
import { createStage } from './stage.js';

const $ = selector => document.querySelector(selector);
const html = document.documentElement;
const shots = [...document.querySelectorAll('.shot')];
const controls = [...document.querySelectorAll('.choices')];
const translations = [...document.querySelectorAll('[data-en], [data-label]')];
const motion = matchMedia('(prefers-reduced-motion: reduce)');
const seek = $('#seek');
const play = $('#play');
const sound = $('#sound');
const stage = $('#stage');
const state = {
  reduced:motion.matches, light:html.dataset.theme === 'pure-frost', en:html.lang === 'en',
  mode:'desktop', cast:'desk', share:'file', layers:false, playing:false,
  frame:frameAt(0,motion.matches), frames:[], orbitX:0, orbitY:0, inspecting:false,
};
const details = {
  desktop:['拖动、缩放和贴边排列窗口。每个应用可独立调整显示比例。','Move, resize and snap windows. Set a different scale for each app.'],
  stage:['把常用应用组合在一起，从侧栏切换任务组。','Group related apps and switch tasks from the side rail.'],
  split:['主区、小窗和分屏并排呈现。多任务模式需使用支持此功能的版本。','Combine a main area, previews and split panes on supported builds.'],
  desk:['连接 Mac、Windows 或浏览器。手边的手机，变成触控板。','Connect to macOS, Windows or your browser with OpalCast.'],
  app:['只打开需要的应用窗口，不占用整个桌面。','Bring just the app you need into a standalone window.'],
  tablet:['另一台 Android 平板也能接收桌面。具体输入能力因设备而异。','Use another Android tablet as a receiver. Input support varies by device.'],
  file:['设备配对并授权后，可浏览手机文件，按需双向传输。','Browse phone files on the computer and move them either way.'],
  clip:['在一端复制文字，换到另一端粘贴。','Copy text on one device and paste it on the other.'],
  notice:['将允许共享的手机通知同步到接收端。','Forward the phone notifications you choose to your receiver.'],
};
const track=$('.timeline');
const elapsed=$('#elapsed');
let anchors=[],film;
let userInput=false,resumeWhenVisible=false,soundOn=false;
let scheduled=0,previous=0,target=0,alignedY=0,rate=13;
let previousStamp='';
const score=createScore(()=>{
  soundOn=false;
  sound.disabled=true;
  audioLabel();
});

function audioLabel() {
  const text=sound.disabled ? (state.en ? 'No audio':'配乐不可用')
    : soundOn ? (state.en ? 'Mute':'关闭配乐') : (state.en ? 'Music':'开启配乐');
  sound.setAttribute('aria-pressed',String(soundOn));
  const resume=!soundOn&&!state.playing&&!sound.disabled;
  sound.setAttribute('aria-label',resume ? (state.en?'Play with music':'开启配乐并播放'):text);
  $('#audioLabel').textContent=text;
}

function save(key, value) {
  try { localStorage.setItem(key, value); }
  catch { /* In private mode the preference only lasts for this visit. */ }
}

function titleFor(index) {
  return shots[index].dataset[state.en ? 'nameEn' : 'name'];
}

const chapters = shots.map((shot, index) => {
  const label = document.createElement('button');
  label.type = 'button';
  label.dataset.jump = index;
  label.style.width = LENGTHS[index] / DURATION * 100 + '%';
  $('#chapters').append(label);
  if (index) {
    const tick = document.createElement('b');
    tick.style.left = CUES[index] / DURATION * 100 + '%';
    $('.track').append(tick);
  }
  return label;
});

function paintControls() {
  const { frame, playing, en } = state;
  const ended = DURATION - frame.seconds < .002;
  audioLabel();
  play.classList.toggle('ended', ended && !playing);
  play.setAttribute('aria-pressed', String(playing));
  play.setAttribute('aria-label', playing ? (en ? 'Pause' : '暂停')
    : ended ? (en ? 'Replay' : '重新播放') : (en ? 'Play film' : '播放短片'));
  $('#prev').disabled = frame.active === 0;
  $('#next').disabled = frame.active === shots.length - 1;
  $('#chapterName').textContent = '0' + (frame.active+1) + '  /  ' + titleFor(frame.active);
  chapters.forEach((button,i) => {
    if (i === frame.active) button.setAttribute('aria-current', 'step');
    else button.removeAttribute('aria-current');
  });
}

function refreshCopy() {
  for (const element of translations) {
    const key = element.hasAttribute('data-en') ? 'textContent' : 'aria-label';
    const attribute = key === 'aria-label';
    if (!element.dataset.zh) element.dataset.zh = attribute ? element.getAttribute(key) : element.innerHTML;
    if (attribute) element.setAttribute(key, state.en ? element.dataset.label : element.dataset.zh);
    else if (state.en) element.textContent = element.dataset.en;
    else element.innerHTML = element.dataset.zh;
  }
  controls.forEach(group => {
    const key = group.dataset.choice;
    const value = state[key];
    for (const btn of group.children) btn.setAttribute('aria-pressed', String(value === btn.dataset.value));
    $('#' + key + 'Detail').textContent = details[value][Number(state.en)];
  });
  chapters.forEach((button, i) => {
    const index = document.createElement('span');
    index.textContent = '0' + (i+1);
    button.replaceChildren(index, titleFor(i));
    button.title = timecode(CUES[i]) + ' · ' + titleFor(i);
  });
  paintControls();
}


// One clock owns camera, UI, native scrolling and the playback head.
// Wheel/touch events only update the target. There is no wheel cancellation
// and no layout measurement or scrollTo loop in the draw path.
function schedule() {
  if (!scheduled && !document.hidden) scheduled=requestAnimationFrame(tick);
}

function tick(now) {
  scheduled=0;
  const dt=previous ? clamp((now-previous)/1000,0,.12) : 1/60;
  previous=now;
  if (state.playing) target=Math.min(DURATION,target+dt);
  const delta=target-state.frame.seconds;
  const settled=Math.abs(delta)<.003;
  const seconds=(state.playing||settled||state.reduced) ? target :
    target-delta*Math.exp(-rate*dt);
  update(seconds);
  if (soundOn) score.sync(seconds,state.playing);
  if (state.playing && target>=DURATION) pause();
  const animating=film?.render(dt,Math.abs(delta)>.008);
  if (state.playing||(!state.reduced&&!settled)||animating) schedule();
  else previous=0;
}

function setChoice(key,value) {
  if (state[key]===value) return;
  state[key]=value;
  const group=controls.find(item=>item.dataset.choice===key);
  for (const btn of group.children) btn.setAttribute('aria-pressed',String(value===btn.dataset.value));
  $('#'+key+'Detail').textContent=details[value][Number(state.en)];
}

function showExamples(frame) {
  const key=['','mode','cast','share'][frame.active];
  if (!key) return;
  const offset=frame.seconds-CUES[frame.active];
  const option=offset<1.45 ? 0 : offset<3 ? 1 : 2;
  const group=controls.find(item=>item.dataset.choice===key);
  setChoice(key,group.children[option].dataset.value);
  if (key==='mode') {
    const layers=offset<.95;
    if (layers!==state.layers) {
      state.layers=layers;
      $('#layers').setAttribute('aria-pressed',String(layers));
    }
  }
}

function update(seconds) {
  const next=frameAt(seconds,state.reduced);
  const old=state.frame;
  state.frame=next;
  if (state.playing && !state.reduced) showExamples(next);
  if (old.active!==next.active) {
    shots[old.active].classList.remove('is-active');
    shots[old.active].inert=true;
    shots[next.active].classList.add('is-active');
    shots[next.active].inert=false;
    paintControls();
  }
  if (next.crossing || old.crossing || next.active!==old.active || next.presence!==old.presence) {
    const style=shots[next.active].style;
    style.setProperty('--alpha',next.presence.toFixed(3));
    style.setProperty('--travel',((next.active-next.t)*24).toFixed(2)+'px');
  }
  track.style.setProperty('--at',(seconds/DURATION*100).toFixed(3)+'%');
  if (Math.abs(seek.valueAsNumber-seconds)>.049) seek.value=seconds;
  const stamp=timecode(seconds);
  if (stamp!==previousStamp || next.active!==old.active) {
    previousStamp=stamp;
    elapsed.textContent=stamp;
    seek.setAttribute('aria-valuetext',stamp+' / '+timecode(DURATION)+' · '+titleFor(next.active));
  }
  if ((next.seconds===DURATION)!==(old.seconds===DURATION)) paintControls();
}

function measure() {
  const width=stage.clientWidth;
  const height=stage.clientHeight;
  const travel=clamp(innerHeight*2.8,1250,2950);
  shots.forEach((el,index)=>el.style.setProperty('--length',Math.round(travel*LENGTHS[index]/DURATION)+'px'));
  const anchorsBefore=anchors;
  anchors=[...shots.map(el=>el.offsetTop),Math.max(1,html.scrollHeight-innerHeight)];
  state.frames=shots.map(()=>({x:width/2,y:height/2,width:width*.96,height:height*.98}));
  if (!anchorsBefore.length) {
    target=remap(window.scrollY,anchors,CUES);
    update(target);
  } else if (!state.playing && anchors.at(-1)!==anchorsBefore.at(-1)) {
    alignTrack(target);
  }
  film?.resize(width,height);
  schedule();
}

function alignTrack(time) {
  alignedY=remap(time,CUES,anchors);
  window.scrollTo({top:alignedY,behavior:'instant'});
}

function pause(align=true) {
  if (!state.playing) return;
  state.playing=false;
  if (soundOn) score.sync(state.frame.seconds,false);
  if (align) alignTrack(target);
  paintControls();
  schedule();
}

function go(seconds,speed=14) {
  pause(false);
  target=clamp(seconds,0,DURATION);
  rate=speed;
  alignTrack(target);
  schedule();
}

function playPause() {
  if (state.playing) return pause();
  if (state.frame.seconds>DURATION-.04) {
    update(0);
    alignTrack(0);
  }
  state.playing=true;
  target=state.frame.seconds;
  alignedY=window.scrollY;
  previous=0;
  paintControls();
  schedule();
}

function jump(step) {
  go(CUES[clamp(step,0,shots.length-1)],10);
}
function takeOver() {
  userInput=true;
  pause();
}

function bindPlayback() {
  $('#duration').textContent=timecode(DURATION);
  seek.max=DURATION;
  seek.oninput=()=>go(seek.valueAsNumber,32);
  for (const button of document.querySelectorAll('[data-jump]')) button.onclick=event=>{
    event.preventDefault();
    jump(Number(button.dataset.jump));
  };
  $('#prev').onclick=()=>jump(state.frame.active-1);
  $('#next').onclick=()=>jump(state.frame.active+1);
  play.onclick=playPause;
  window.addEventListener('keydown',event=>{
    userInput=true;
    if (event.altKey||event.ctrlKey||event.metaKey||event.target===seek) return;
    if (event.key===' '&&!event.target.closest('a,button,input')) {
      event.preventDefault();
      playPause();
    } else if (/^[1-4]$/.test(event.key)) jump(Number(event.key)-1);
    else if (['ArrowRight','ArrowLeft'].includes(event.key)) {
      event.preventDefault();
      jump(state.frame.active+(event.key==='ArrowRight'?1:-1));
    } else if (['ArrowDown','ArrowUp','Home','End','PageDown','PageUp','Escape'].includes(event.key)) pause();
  });
  window.addEventListener('scroll',()=>{
    const y=window.scrollY;
    if (Math.abs(y-alignedY)<.7) return;
    pause(false);
    alignedY=y;
    target=remap(y,anchors,CUES);
    rate=15;
    schedule();
  },{passive:true});
  window.addEventListener('wheel',takeOver,{passive:true});
  window.addEventListener('pointerdown',event=>{
    userInput=true;
    if (!event.target.closest('#play,#sound')) pause();
  },{passive:true});
  document.addEventListener('visibilitychange',()=>{
    if (document.hidden) {
      resumeWhenVisible=state.playing || resumeWhenVisible;
      pause(false);
      cancelAnimationFrame(scheduled);
      scheduled=0;
    } else {
      if (resumeWhenVisible && !state.reduced && !state.playing) playPause();
      resumeWhenVisible=false;
      schedule();
    }
  });
}

function bindOptions() {
  for (const group of controls) group.addEventListener('click',event=>{
    const value=event.target.closest('button')?.dataset.value;
    if (!value) return;
    pause();
    setChoice(group.dataset.choice,value);
    schedule();
  });
  $('#layers').onclick=event=>{
    pause();
    state.layers=!state.layers;
    event.currentTarget.setAttribute('aria-pressed',String(state.layers));
    schedule();
  };
  $('#theme').onclick=()=>{
    state.light=!state.light;
    html.dataset.theme=state.light?'pure-frost':'prism-pulse';
    save(THEME_KEY,html.dataset.theme);
    schedule();
  };
  $('#language').onclick=()=>{
    state.en=!state.en;
    html.lang=state.en?'en':'zh-CN';
    save(LANG_KEY,state.en?'en':'zh');
    refreshCopy();
    schedule();
  };
  motion.addEventListener('change',event=>{state.reduced=event.matches;pause();schedule();});
  if (!window.AudioContext || !window.OfflineAudioContext) {
    sound.disabled=true;
    audioLabel();
    return;
  }
  sound.onclick=()=>{
    soundOn=!soundOn;
    if (soundOn && !state.playing) playPause();
    audioLabel();
    score.toggle(soundOn,state.frame.seconds,state.playing);
  };
}

function bindOrbit() {
  let start;
  stage.addEventListener('pointerdown', event => {
    if (!event.isPrimary || event.button !== 0) return;
    state.inspecting = true;
    state.orbitX=state.orbitY=0;
    stage.setPointerCapture(event.pointerId);
    start = { x:event.clientX, y:event.clientY };
  });
  stage.addEventListener('pointermove', event => {
    if (!state.inspecting || !event.isPrimary) return;
    state.orbitX = clamp((event.clientX - start.x) / 200,-.8,.8);
    state.orbitY = clamp((event.clientY - start.y) / 280,-.48,.48);
    schedule();
  });
  const release = () => { state.inspecting = false; schedule(); };
  stage.addEventListener('lostpointercapture', release);
  window.addEventListener('blur', release);
}

html.classList.add('ready');
shots.forEach((shot,i)=>shot.inert=i!==0);
bindPlayback();
bindOptions();
bindOrbit();
refreshCopy();
measure();
window.addEventListener('resize',measure);
film=createStage(stage,state,schedule,()=>{
  if (state.reduced||userInput||window.scrollY||location.hash) return;
  if (document.hidden) resumeWhenVisible=true;
  else playPause();
});
