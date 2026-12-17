import * as T from './vendor/three.module.min.js';
import {
  makeRoundedPlaneGeo, roundedRectShape,
} from '../experience/window_sim.js';
import { lightStage } from './light.js';
import { signal } from './volume.js';
import { outputRatio } from './density.js';
import { textureSurface } from './art.js';

function mesh(parent,geo,material,x=0,y=0,z=0) {
  const object=new T.Mesh(geo,material);
  object.position.set(x,y,z);
  parent.add(object);
  return object;
}

function slab(parent,w,h,r,depth,z,material) {
  const b=Math.min(.016,depth*.21,r*.4);
  const geo=new T.ExtrudeGeometry(roundedRectShape(T,w,h,r),{
    depth:depth-b*2,bevelSize:b,bevelThickness:b,bevelSegments:2,curveSegments:8,
  });
  return mesh(parent,geo,material,0,0,z-depth+b);
}

function face(parent,w,h,r,z,material) {
  return mesh(parent,makeRoundedPlaneGeo(T,w,h,r),material,0,0,z);
}

function metal(color,roughness=.235) {
  return new T.MeshPhongMaterial({color,specular:0xc4f2f0,shininess:17/roughness});
}

function shadowMap() {
  const el=textureSurface(256,256);
  const g=el.getContext('2d');
  g.shadowColor='#061127';
  g.shadowBlur=24;
  g.fillStyle='#061127';
  g.beginPath();
  g.roundRect(31,31,194,194,26);
  g.fill();
  return new T.CanvasTexture(el);
}

function shadow(parent,texture,depth) {
  return mesh(parent,new T.PlaneGeometry(1.32,1.34),
    new T.MeshBasicMaterial({map:texture,transparent:true,opacity:.48,depthWrite:false}),
    0,-.022,depth);
}

function shell(scene,size,texture,isPhone) {
  const [w,h]=size;
  const body=new T.Group();
  scene.add(body);
  const bezel=isPhone ? .039:.095;
  const corner=isPhone ? .14:.15;
  const width=w+bezel*2;
  const height=h+bezel*2;
  const rim=metal(0xc0d3e7);
  slab(body,width+.021,height+.021,corner+.041,.128,-.009,metal(0x407179));
  face(body,width,height,corner+.033,-.004,new T.MeshBasicMaterial({color:0x07151d}));
  const screen=face(body,w,h,corner,0,new T.MeshBasicMaterial({map:texture}));
  const camera=mesh(body,new T.CircleGeometry(isPhone ? .035:.022,28),new T.MeshBasicMaterial({color:0x061120}),
    0,isPhone?h/2-.053:h/2+.047,.006);
  mesh(camera,new T.CircleGeometry(.011,22),metal(0x408db9),.004,.003,.003);
  if (isPhone) {
    for(const [pos,keyH] of [[.55,.36],[.07,.21]]){
      const button=slab(body,.022,keyH,.008,.064,-.047,rim);
      button.position.x=width/2+.024;
      button.position.y=pos;
    }
  }
  return {body,screen};
}

function pedestal(body) {
  const stand=new T.Group();
  body.add(stand);
  stand.position.set(0,-1.46,-.10);
  const support=slab(stand,.63,.72,.055,.16,-.02,metal(0xa9bed7));
  support.position.y=-.28;
  support.rotation.x=.28;
  const foot=slab(stand,1.97,.085,.035,.82,.37,metal(0xa5bdd9));
  foot.position.y=-.611;
  return stand;
}

function appLayer(parent,texture,shade,radius) {
  const group=new T.Group();
  parent.add(group);
  shadow(group,shade,-.017);
  // Match the artwork's real aspect before normalizing the layer. A
  // square corner stretched into a wide card used to expose the backing.
  const aspect=texture.image.width/texture.image.height;
  const edge=slab(group,aspect+.003,1.003,radius+.002,.011,-.002,metal(0x699498));
  const pane=face(group,aspect,1,radius,0,new T.MeshBasicMaterial({map:texture,alphaTest:.3}));
  edge.scale.x=pane.scale.x=1/aspect;
  return group;
}

function hardware(scene,textures) {
  const shade=shadowMap();
  const desktop=shell(scene,[4.8,3],textures.desktop,false);
  const stand=pedestal(desktop.body);
  const phone=shell(scene,[1.12,2.425],textures.phone,true);
  shadow(phone.body,shade,-.17).scale.set(1.25,2.55,1);
  const windows=[['gallery',29/578],['files',29/487],['music',31/345]]
    .map(([key,radius])=>appLayer(desktop.body,textures[key],shade,radius));
  const transfer=appLayer(scene,textures.transfer,shade,36/220);
  return shot=>{
    desktop.body.position.set(...shot.tablet);
    desktop.body.scale.setScalar(shot.bodyScale);
    desktop.body.rotation.y=shot.turn;
    desktop.screen.material.map=shot.castConnection ? textures.companion : textures.desktop;
    stand.visible=shot.stand>.002;
    stand.scale.set(1,Math.max(.001,shot.stand),1);
    windows.forEach((pane,index)=>{
      const {x,y,z,w,h}=shot.windows[index];
      pane.visible=w>.004;
      pane.position.set(x,y,z);
      pane.rotation.set(0,shot.windows[index].turn,shot.windows[index].bank);
      pane.scale.set(w,h,1);
    });
    const [x,y,z,yaw,pitch,roll,scale]=shot.phone;
    phone.body.visible=scale>.005;
    phone.body.position.set(x,y,z);
    phone.body.rotation.set(pitch,yaw,roll);
    phone.body.scale.setScalar(scale);
    phone.screen.material.map=shot.castConnection ? textures.paired : textures.phone;
    const [u,v,d,amount]=shot.card;
    transfer.visible=amount>.002;
    transfer.position.set(u,v,d);
    transfer.rotation.set(0,shot.yaw*.62,-.025);
    transfer.scale.set(2.78*amount,.837*amount,1);
  };
}

export function makeRenderer(canvas,gl,surfaces) {
  const renderer=new T.WebGLRenderer({canvas,context:gl,alpha:true});
  const scene=new T.Scene();
  const camera=new T.PerspectiveCamera(29,1,.1,220);
  const light=lightStage(scene);
  const connect=signal(scene);
  const textures={};
  for(const [key,source] of Object.entries(surfaces)){
    const texture=new T.CanvasTexture(source);
    texture.colorSpace=T.SRGBColorSpace;
    textures[key]=texture;
  }
  const position=hardware(scene,textures);
  let height,ratio;
  return {
    resize(w,h) {
      height=h;
      // A transparent widescreen canvas need not shade empty side gutters.
      w=Math.min(w,Math.ceil(h*1.96));
      canvas.style.width=w+'px';
      canvas.style.marginInline='auto';
      ratio=outputRatio(w,h,devicePixelRatio);
      renderer.setPixelRatio(ratio);
      renderer.setSize(w,h,false);
      camera.aspect=w/h;
      camera.updateProjectionMatrix();
    },
    reduce() {
      const min=Math.min(ratio,Math.max(1.125,ratio*.78));
      if (renderer.getPixelRatio()-min<.05) return false;
      renderer.setPixelRatio(min);
      return true;
    },
    recover() {
      if (renderer.getPixelRatio()<ratio-.05) renderer.setPixelRatio(ratio);
    },
    render(state,shot) {
      const {yaw,pitch,roll,scale}=shot;
      const distance=height/(2*scale*Math.tan(camera.fov*Math.PI/360));
      camera.position.setFromSphericalCoords(distance,Math.PI/2-pitch,yaw);
      camera.lookAt(0,0,0);
      camera.rotateZ(roll);
      position(shot);
      connect(shot,state.light,renderer.getPixelRatio());
      light(shot.clock);
      renderer.render(scene,camera);
    },
    refresh(screens,keys=Object.keys(screens)) {
      for(const key of keys) {
        const map=textures[key],next=screens[key];
        // A WebGL2 texture's allocated storage cannot be resized in place.
        if (map.image.width!==next.width||map.image.height!==next.height) map.dispose();
        map.image=next;
        map.needsUpdate=true;
      }
    },
    dispose() {
      const materials=new Set();
      scene.traverse(item=>{
        item.geometry?.dispose();
        if (item.material) materials.add(item.material);
      });
      for(const material of materials) {
        material.map?.dispose();
        material.dispose();
      }
      renderer.dispose();
    },
  };
}
