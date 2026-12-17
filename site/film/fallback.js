// If WebGL is unavailable or still misses frames after reducing resolution,
// reuse the same artwork and camera in the browser's 3D layer compositor.
// Canvases are painted once, not copied from CPU to GPU on every frame.
function element(parent,kind,style) {
  const node=document.createElement(kind);
  node.style.cssText='position:absolute;left:0;top:0;transform-style:preserve-3d;'+style;
  parent.append(node);
  return node;
}

function panel(parent,width,height,radius,bezel=0) {
  const node=element(parent,'canvas','');
  Object.assign(node.style,{
    width:width+'px',height:height+'px',marginLeft:-width/2+'px',marginTop:-height/2+'px',
    borderRadius:radius+'px',backfaceVisibility:'hidden',
    boxShadow:bezel ? '0 0 0 '+bezel+'px #051113,0 0 0 '+(bezel+2)+'px #82c5c9,0 18px 40px #00151875'
      : '0 0 0 1px #b2ffff75,0 7px 23px #00192280',
  });
  return node;
}

const xyz=(x,y,z)=>'translate3d('+x*100+'px,'+(-y*100)+'px,'+z*100+'px)';
const rotate=(axis,angle)=>'rotate'+axis+'('+angle+'rad)';

export function compositor(container,screens) {
  const root=element(container,'div','left:50%;top:50%;');
  const board=element(root,'div','');
  const phone=element(root,'div','');
  const stand=element(board,'div','background:linear-gradient(90deg,#73919a,#d5e7ea,#536371);width:52px;height:49px;top:157px;left:-26px;transform-origin:top');
  element(stand,'div','width:178px;height:7px;top:44px;left:-63px;border-radius:4px;background:#9db4bb');
  const pieces={
    desktop:panel(board,480,300,14,9),
    companion:panel(board,480,300,14,9),
    gallery:panel(board,100,100,5),
    files:panel(board,100,100,5),
    music:panel(board,100,100,5),
    phone:panel(phone,112,243,13,4),
    paired:panel(phone,112,243,13,4),
    transfer:panel(root,278,84,13),
  };
  const route=element(root,'div','border-bottom:2px dashed #5de3cc;border-radius:50%;width:402px;height:96px;left:-201px;top:72px;');
  const packet=element(root,'div','border-radius:50%;width:8px;height:8px;background:#d6fffb;box-shadow:0 0 13px #09ffe1;');
  function refresh(inputs,keys=Object.keys(inputs)) {
    for (const key of keys){
      const node=pieces[key],source=inputs[key];
      node.width=source.width;node.height=source.height;
      node.getContext('2d',{willReadFrequently:true}).drawImage(source,0,0);
    }
  }
  let previousPaired;
  refresh(screens);
  return {
    refresh,
    resize(w,h) {container.style.perspective=h/(2*Math.tan(14.5*Math.PI/180))+'px';},
    render(state,shot) {
      const {yaw,pitch,roll,scale,castConnection:paired}=shot;
      const ratio=scale/100;
      root.style.transform=rotate('Z',roll)+rotate('X',-pitch)+rotate('Y',-yaw)+'scale3d('+ratio+','+ratio+','+ratio+')';
      board.style.transform=xyz(...shot.tablet)+rotate('Y',shot.turn)+'scale('+shot.bodyScale+')';
      const [x,y,z,yawPhone,pitchPhone,rollPhone,size]=shot.phone;
      phone.style.transform=xyz(x,y,z)+rotate('Z',-rollPhone)+rotate('Y',yawPhone)+rotate('X',-pitchPhone)+'scale('+size+')';
      if (paired!==previousPaired) {
        pieces.companion.hidden=pieces.paired.hidden=!paired;
        pieces.desktop.hidden=pieces.phone.hidden=paired;
        previousPaired=paired;
      }
      stand.style.transform='translateZ(-10px) scaleY('+shot.stand+')';
      for(const {key,x,y,z,w,h,turn,bank} of shot.windows) {
        pieces[key].style.transform=xyz(x,y,z)+rotate('Y',turn)+rotate('Z',-bank)+'scale('+w+','+h+')';
      }
      const [cx,cy,cz,k]=shot.card;
      pieces.transfer.style.transform=xyz(cx,cy,cz)+rotate('Y',yaw*.62)+'scale('+k+')';
      const progress=(shot.clock*.78)%1;
      packet.style.transform=xyz((x<0?1:-1)*(progress-.5)*4,-1.23-.43*Math.sin(progress*Math.PI),.2);
      route.style.opacity=packet.style.opacity=shot.connection;
    },
  };
}
