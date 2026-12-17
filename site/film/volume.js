import * as T from './vendor/three.module.min.js';

// A single draw call for the two paths between the physical devices.
// The endpoints stay attached while the phone and camera change position.
export function signal(scene) {
  const geometry=new T.BufferGeometry();
  const coordinates=[];
  for(let channel=0;channel<2;channel++){
    for(let i=0;i<=124;i++) coordinates.push(i/124,channel-.5,0);
  }
  geometry.setAttribute('position',new T.Float32BufferAttribute(coordinates,3));
  const uniforms={
    start:{value:new T.Vector3()},end:{value:new T.Vector3()},
    clock:{value:0}, power:{value:1}, pixel:{value:1},
  };
  const material=new T.ShaderMaterial({
    uniforms,transparent:true,blending:T.AdditiveBlending,depthWrite:false,
    vertexShader:`
      uniform vec3 start,end;
      uniform float clock,pixel;
      varying float strength;
      varying float strand;
      void main(){
        float t=position.x;
        float lane=position.y;
        vec3 p=mix(start,end,t);
        float arc=sin(t*3.14159265);
        p.y-=arc*(.87+.17*lane+.064*sin(clock*2.2+t*5.));
        p.z+=arc*(.46+.058*lane);
        float u=fract(t-clock*.52-.086*lane);
        float pulse=exp(-(1.-u)*13.);
        strand=lane;
        strength=pulse;
        gl_Position=projectionMatrix*modelViewMatrix*vec4(p,1.);
        gl_PointSize=pixel*mix(4.5,19.,pow(pulse,1.5));
      }
    `,
    fragmentShader:`
      uniform float power;
      varying float strength;
      varying float strand;
      void main(){
        float radius=length(gl_PointCoord-.5);
        vec3 hue=mix(vec3(.02,.75,1.),vec3(.32,1.,.70),strand*.5+.5);
        vec3 light=mix(hue,vec3(1.),strength*exp(-radius*radius*90.));
        float alpha=exp(-radius*radius*24.)*(.39+strength*1.28);
        gl_FragColor=vec4(light,alpha*power);
      }
    `,
  });
  const stream=new T.Points(geometry,material);
  stream.frustumCulled=false;
  scene.add(stream);
  return (shot,light,ratio)=>{
    const [x,y,z,,,,scale]=shot.phone;
    const side=x<0?1:-1;
    stream.visible=shot.connection>.05;
    uniforms.start.value.set(x+side*.52*scale,y-.67*scale,z+.04);
    uniforms.end.value.set(shot.tablet[0]+side*1.68,shot.tablet[1]-1.15,.24);
    uniforms.power.value=shot.connection*(light ? .6:1);
    uniforms.clock.value=shot.clock;
    uniforms.pixel.value=Math.max(.55,Math.min(1.8,shot.scale*ratio/115));
  };
}
