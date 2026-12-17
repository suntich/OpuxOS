import test from 'node:test';
import assert from 'node:assert/strict';
import { CUES,DURATION,frameAt,framing,remap,timecode } from './timeline.js';
import { outputRatio,artworkTier } from './density.js';
import { composition,selectedLayout } from './sequence.js';

const state={
  frames:CUES.slice(1).map((_,i)=>({x:i%2?480:960, y:440, width:720, height:530})),
  mode:'desktop',cast:'desk',
};
const rig={
  orbitX:0,orbitY:0,layers:1,stand:1,
  layout:selectedLayout({...state,frame:frameAt(0)}),
};
const compose=(seconds,reduced=false)=>composition({...state,reduced,frame:frameAt(seconds,reduced)},rig);

test('native scroll, time and seek all share the same nonuniform chapter positions',()=>{
  const anchors=[0,620,1330,1990,2800];
  for(let y=0;y<=anchors.at(-1);y+=6){
    const seconds=remap(y,anchors,CUES);
    assert.ok(Math.abs(remap(seconds,CUES,anchors)-y)<1e-8);
  }
  assert.equal(remap(-6,anchors,CUES),0);
  assert.equal(remap(1e6,anchors,CUES),DURATION);
  assert.equal(timecode(DURATION),'00:25');
});

test('the first and last shot are held on their cue, never an empty last viewport',()=>{
  for(let i=0;i<CUES.length-1;i++){
    const frame=frameAt(CUES[i]);
    assert.equal(frame.active,i);
    assert.equal(frame.presence,1);
    assert.deepEqual(framing(state.frames,frame),state.frames[i]);
  }
  assert.equal(frameAt(1e6).presence,1);
  assert.equal(frameAt(-1).active,0);
  assert.equal(frameAt(DURATION).active,3);
});

test('normal playback moves camera and separates the windows in the first second',()=>{
  const start=compose(0), later=compose(1), hero=compose(3);
  assert.ok(Math.abs(start.yaw-later.yaw)>.08);
  assert.ok(Math.abs(start.yaw-hero.yaw)>1);
  assert.ok(start.windows[2].z>start.windows[0].z);
  assert.notDeepEqual(start.phone,hero.phone);
  assert.ok(start.windows[2].z>compose(14).windows[2].z+.7);
});

test('reduced motion keeps the camera and devices completely still between cuts',()=>{
  for(const t of [0,6,12.5,18.5]) {
    assert.deepEqual(compose(t,true),compose(t+1.25,true));
  }
});

test('all frames have bounded transforms, with usable alternatives for each product state',()=>{
  for(let i=0;i<=DURATION*60;i++){
    const f=frameAt(i/60);
    assert.ok(f.presence>=0&&f.presence<=1);
    const shot=compose(i/60);
    assert.ok(shot.scale>0 && shot.scale<500);
    assert.ok(shot.windows.every(({x,y,w,h,z})=>[x,y,w,h,z].every(Number.isFinite)&&w>=0&&h>=0));
  }
  const second=frameAt(CUES[1]);
  const options=['desktop','stage','split'].map(mode=>selectedLayout({...state,frame:second,mode}));
  assert.equal(new Set(options).size,3);
  const app=selectedLayout({...state,frame:frameAt(13),cast:'app'});
  assert.equal(app.filter(([, ,w])=>w>0).length,1);
});

test('retina art follows zoom while large framebuffers stay bounded',()=>{
  assert.equal(outputRatio(1440,572,2),2);
  assert.ok(outputRatio(1920,688,2)>=1.95);
  assert.ok(outputRatio(3840,1536,2)>=1);
  assert.ok(outputRatio(3840,1536,2)**2*3840*1536<=8300000);
  assert.equal(artworkTier(390,486,3),1);
  assert.equal(artworkTier(1440,572,2),1.25);
  assert.ok(artworkTier(1920,830,2)>=1.5);
});
