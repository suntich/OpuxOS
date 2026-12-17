import { CUES, DURATION } from './timeline.js';

// “Signal Path” — an original 25 s miniature. Two 5/4 bars per shot, with
// five distinct voices. Render once to stereo PCM off the animation path;
// transport changes only reconnect a single buffer, never a running sequencer.
const pulse=DURATION/40;
const midi=n=>440*2**((n-69)/12);
const chords=[
  [38,50,57,60,64,65],  // Dm9
  [34,53,57,60,62,65],  // Bbmaj9
  [41,53,57,60,64,67],  // Fmaj9
  [36,48,55,60,62,67],  // Csus2
  [38,50,57,60,64,65],
];
const motifs=[
  [14,9,12,16,14,9],
  [17,12,14,21,17,14],
  [16,19,24,21,19,16],
  [19,14,12,7,14,9],
];
const airy=[0,1,.23,.09,.035,.011];
const keys=[0,1,.42,.083,.096,.016,.018];

export async function renderScore() {
  const rate=44100;
  const ctx=new OfflineAudioContext(2,Math.ceil(rate*DURATION),rate);
  const wave=harmonics=>ctx.createPeriodicWave(new Float32Array(harmonics.length),Float32Array.from(harmonics));
  const pad=wave(airy),key=wave(keys);
  const bus=ctx.createGain();
  const compressor=ctx.createDynamicsCompressor();
  compressor.threshold.value=-15;
  compressor.knee.value=10;
  compressor.ratio.value=2.2;
  compressor.attack.value=.024;
  compressor.release.value=.17;
  const level=ctx.createGain();
  level.gain.setValueAtTime(0,0).linearRampToValueAtTime(.83,.22)
    .setValueAtTime(.83,DURATION-1.55).linearRampToValueAtTime(0,DURATION-.055);
  bus.connect(compressor).connect(level).connect(ctx.destination);
  const ambience=ctx.createGain();
  for(const pan of [-.78,.78]) {
    const echo=ctx.createDelay();
    echo.delayTime.value=pulse*(pan<0 ? .75:1.25);
    const damping=ctx.createBiquadFilter();
    damping.frequency.value=2200;
    const gain=ctx.createGain();
    gain.gain.value=.34;
    const stereo=ctx.createStereoPanner();
    stereo.pan.value=pan;
    ambience.connect(echo).connect(damping).connect(gain).connect(stereo).connect(bus);
    gain.connect(echo);
  }
  function note(at,hz,duration,attack,volume,timbre,pan=0,wet=false,slide=0) {
    const osc=ctx.createOscillator();
    if (timbre) osc.setPeriodicWave(timbre);
    osc.frequency.setValueAtTime(hz,at);
    if (slide) osc.frequency.exponentialRampToValueAtTime(slide,at+.105);
    const env=ctx.createGain();
    const fade=timbre===pad?duration*.56:attack+.03;
    env.gain.setValueAtTime(0,at).linearRampToValueAtTime(volume,at+attack)
      .linearRampToValueAtTime(volume*.77,at+fade)
      .exponentialRampToValueAtTime(.00005,at+duration);
    const stereo=ctx.createStereoPanner();
    stereo.pan.value=pan;
    osc.connect(env).connect(stereo).connect(bus);
    if (wet) stereo.connect(ambience);
    osc.start(at);
    osc.stop(at+duration+.012);
  }
  for(let part=0;part<4;part++){
    const start=part*10*pulse;
    const chord=chords[part];
    // A gently detuned stereo bed blooms into each cut.
    for(const [i,n] of chord.slice(1).entries()) {
      for(const side of [-1,1]) {
        note(start,midi(n)*(1+side*.0019),8.9,.56+i*.036,.026,pad,side*(.28+i*.14));
      }
    }
    for(const [i,n] of motifs[part].entries()) {
      const at=start+[0,1.5,3,5,6.5,8.5][i]*pulse;
      note(at,midi(60+n),1.62,.014,i%3 ? .056:.084,key,Math.sin(i*1.3)*.4,true);
    }
    for(let step=0;step<20;step++) {
      if (part===3&&step>=12) break;
      const at=start+step*pulse*.5;
      if (step%5===0 || step%5===3) {
        const low=midi(chord[0]+(step%5===3?12:0));
        note(at,low,.83,.027,step%5===0 ? .126:.066,pad);
      }
      if((step%5===0 || step===14) && (part || step>4)) {
        note(at,101,.38,.006,.115,null,0,false,47);
      }
      if((part===1||part===2) && step%5!==0) {
        const degree=[1,4,2,3,5][step%5];
        note(at,midi(chord[degree]+12),.39,.008,.027,key,Math.sin(step*.75)*.61,true);
      }
    }
    if (part>0) note(CUES[part]-.86,midi(chord[4]+12),1.65,.77,.06,pad,.25,true);
  }
  // Resolve the motif before the picture comes to rest.
  for(const [i,n] of chords[4].entries()) note(22.5+i*.05,midi(n),2.65,.18,.07,pad,i*.16-.4);
  note(22.5,midi(74),2.05,.018,.078,key,0,true);
  return ctx.startRendering();
}

export function createScore(onUnavailable) {
  let ctx,buffer,source,rendering,gate;
  let enabled=false, playing=false, position=0, startClock=0;

  function silence() {
    if (!source) return;
    const now=ctx.currentTime;
    gate.gain.cancelScheduledValues(now);
    gate.gain.setTargetAtTime(0,now,.009);
    source.stop(now+.047);
    source=null;
  }
  function sync(seconds,play) {
    position=seconds;
    playing=play;
    if (!enabled||!playing||seconds>=DURATION) return silence();
    if (!buffer || ctx.state!=='running') return;
    // Recover only after real throttling; don't chase small RAF/audio jitter.
    const now=ctx.currentTime;
    if (source && Math.abs(now-startClock-seconds)<.15) return;
    silence();
    gate=ctx.createGain();
    gate.gain.setValueAtTime(0,now).linearRampToValueAtTime(1,now+.036);
    source=ctx.createBufferSource();
    source.buffer=buffer;
    source.connect(gate).connect(ctx.destination);
    source.start(now,seconds);
    startClock=now-seconds;
  }
  function toggle(on,seconds,play) {
    enabled=on;
    sync(seconds,play);
    if (!enabled) return;
    try {
      if (!ctx) {
        ctx=new AudioContext();
        ctx.onstatechange=()=>{ if (ctx.state==='running') sync(position,playing); };
      }
      const unlocked=ctx.resume();
      rendering??=renderScore();
      Promise.all([unlocked,rendering]).then(([,pcm])=>{
        buffer=pcm;
        sync(position,playing);
      }).catch(failed);
    } catch { failed(); }
  }
  function failed() {
    enabled=false;
    silence();
    onUnavailable();
  }
  return {toggle,sync};
}
