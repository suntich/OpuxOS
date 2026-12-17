import * as T from './vendor/three.module.min.js';

// Physical edges and a narrow travelling key instead of a full-screen
// post-processing pass. No offscreen PMREM or per-frame environment bake.
export function lightStage(scene) {
  scene.add(new T.HemisphereLight(0xe6fffa,0x286289,1.48));
  const key=new T.DirectionalLight(0xe8fff9,2.4);
  const rim=new T.DirectionalLight(0x41f6cf,2.8);
  rim.position.set(3,-2,-1);
  scene.add(key,rim);
  return (time)=>key.position.set(Math.sin(time*1.54)*5,3.8,2.4);
}
