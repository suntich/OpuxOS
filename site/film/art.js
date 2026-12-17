// Original illustrative desktop, not a remote screen. Can be composited in
// 2D and sampled by separate physical surfaces in the WebGL shot.
const white = '#f7fbff';
const ink = '#19304d';
const ice = '#a5ecff';
const font = '-apple-system,BlinkMacSystemFont,"PingFang SC",sans-serif';

// These textures are painted once and uploaded to the GPU. Keeping their
// backing store on the CPU avoids blocking first paint on seven additional
// GPU surfaces, particularly on low-power or headless browser contexts.
export function textureSurface(w,h) {
  if (typeof OffscreenCanvas === 'function') {
    const surface = new OffscreenCanvas(w,h);
    if (surface.getContext('2d',{willReadFrequently:true})) return surface;
  }
  const el = document.createElement('canvas');
  el.width=w; el.height=h;
  el.getContext('2d',{willReadFrequently:true});
  return el;
}

function canvas(w,h,paint,scale) {
  const ww=Math.round(w*scale),hh=Math.round(h*scale);
  const el=textureSurface(ww,hh);
  const g = el.getContext('2d');
  g.setTransform(ww/w,0,0,hh/h,0,0);
  g.lineCap = g.lineJoin = 'round';
  paint(g,w,h);
  return el;
}

function gradient(g,x,y,w,h,...colors) {
  const fill = g.createLinearGradient(x,y,x+w,y+h);
  colors.forEach((color,i) => fill.addColorStop(i/(colors.length-1), color));
  return fill;
}

function box(g,x,y,w,h,r,fill,stroke) {
  g.beginPath();
  g.roundRect(x,y,w,h,r);
  g.fillStyle = fill;
  g.fill();
  if (stroke) { g.strokeStyle = stroke; g.lineWidth = 2; g.stroke(); }
}

function label(g,value,x,y,size,fill=white,weight=580,align='left') {
  g.fillStyle = fill;
  g.font = weight + ' ' + size + 'px ' + font;
  g.textAlign = align;
  g.fillText(value,x,y);
}

function dot(g,x,y,r,fill=white) {
  g.beginPath();
  g.arc(x,y,r,0,2*Math.PI);
  g.fillStyle = fill;
  g.fill();
}

function line(g,path,color=white,width=3) {
  g.strokeStyle = color;
  g.lineWidth = width;
  g.stroke(new Path2D(path));
}

function glow(g,x,y,r,color) {
  const plume = g.createRadialGradient(x,y,2,x,y,r);
  plume.addColorStop(0,color);
  plume.addColorStop(1,color.slice(0,7)+'00');
  g.fillStyle = plume;
  g.fillRect(x-r,y-r,2*r,2*r);
}

// Hand-drawn opal folds. Leave the top edge dark for the status bar.
function wallpaper(g,w,h) {
  box(g,0,0,w,h,0,gradient(g,0,0,w,h,'#083068','#006d9c','#42d1ef','#316bcc','#241650'));
  glow(g,w*.58,h*.23,h*.82,'#41ffd4ba');
  g.save();
  g.scale(w/1440,h/900);
  const colors = [
    ['#b0fff6','#17bdda','#2257bd','#0e2659'],
    ['#b8e7ff','#7369e6','#3135b4','#24195d'],
    ['#bdfff2','#19c8d6','#153ba5','#061845'],
    ['#daf8ff','#5094ed','#145dba','#092254'],
  ];
  for (let i=0;i<4;i++) {
    const path = new Path2D('M-120 '+ (225+i*142) +
      ' C380 ' + (740+i*94) + ' 815 ' + (-300+i*305) +
      ' 1550 ' + (140+i*70) + ' V980 H-120Z');
    g.fillStyle = gradient(g,720,110+i*138,200,540,...colors[i]);
    g.fill(path);
    g.strokeStyle = '#ddffff9e';
    g.lineWidth = 3;
    g.stroke(path);
  }
  glow(g,1100,440,420,'#47f9f576');
  glow(g,144,855,460,'#5565ff80');
  g.restore();
}

const glyphs = [
  'M-14 -12h10v10h-10zM4 -12h10v10H4zM-14 4h10v10h-10zM4 4h10v10H4z',
  'M-15 -11H-3L0 -7H15V12H-15Z M-14 -2H14',
  'M-15 -13H15V13H-15ZM-14 9L-4 -2L2 4L7 -1L15 8M6 -6H7',
  'M-14 12L-6 -6L14 -13L6 6Z M-6 -6L6 6',
  'M-13 -12H13V12H-13Z M-12 -4H12M-7 -15V-9M7 -15V-9M-6 3H1',
  'M-7 10V-10L12 -14V6M-7 -4L12 -8M-7 10a5 4 0 1 1-10 0a5 4 0 1 1 10 0M12 6a5 4 0 1 1-10 0a5 4 0 1 1 10 0',
  'M0 -15A15 15 0 1 1-13 7L-16 15L-8 12M-13 7A15 15 0 0 1 0-15M-7 -3H7M-7 4H4',
  'M-13 -12H13V8H-13zM-6 15H6M0 9V15',
  'M-15 -9H-6M3 -9H15M-15 6H2M10 6H15M-6 -9a4 4 0 1 0 8 0a4 4 0 1 0-8 0M2 6a4 4 0 1 0 8 0a4 4 0 1 0-8 0',
];
const palette=['#0b4c89','#187ff1','#ff596d','#1579da','#fa7230','#d83388','#23be84','#363ec9','#407196'];

function icon(g,i,x,y,size) {
  g.save();
  g.translate(x,y);
  g.scale(size/54,size/54);
  box(g,-27,-27,54,54,14,gradient(g,-10,-27,10,90,'#ffffff',palette[i],palette[i]),'#ffffff50');
  line(g,glyphs[i],white,3.2);
  g.restore();
}

function desktop(g,w,h) {
  wallpaper(g,w,h);
  box(g,0,0,w,54,0,'#0e234364');
  icon(g,0,39,27,34);
  label(g,'OpalDesk',70,36,26);
  line(g,'M1230 22Q1247 8 1264 22M1236 28Q1247 19 1258 28M1243 34H1250',white,4);
  box(g,1284,18,41,20,5,'#ffffff35','#ffffff');
  box(g,1288,22,29,12,2,white);
  label(g,'09:41',1340,36,24);
  box(g,343,h-111,754,93,36,'#c8ecff55','#e5f7ff7a');
  for(let i=0;i<9;i++){
    const x=394+i*81;
    icon(g,i,x,h-68,60);
    if ([1,2,5].includes(i)) dot(g,x,h-29,3);
  }
}

function chrome(g,w,h,name,i=2,dark=false) {
  box(g,1,1,w-2,h-2,29,dark?'#152137':'#f4f8ff','#ffffffba');
  icon(g,i,37,34,36);
  label(g,name,68,43,23,dark?white:ink);
  const x=w-119;
  line(g,'M'+x+' 34h16m27 -7h14v14h-14zm42 -1l16 16m-16 0l16 -16',dark?white:ink);
  box(g,0,66,w,2,0,dark?'#ffffff18':'#0e468421');
}

// Sunset panorama for the gallery app. Deterministic ridges stay fixed
// when changing language or switching between renderers.
function panorama(g,w,h) {
  g.save();
  g.beginPath();
  g.roundRect(0,0,w,h,16);
  g.clip();
  g.scale(w/800,h/460);
  box(g,0,0,800,460,0,gradient(g,0,0,0,460,'#524579','#ec7593','#ffb17a','#df6e7d','#383173'));
  glow(g,535,202,250,'#ffdd94bc');
  dot(g,535,202,58,'#ffefc5');
  const peaks = ['#eb8c83','#bd6480','#8e4d80','#42396c','#172e58'];
  peaks.forEach((color,n)=>{
    g.beginPath();
    g.moveTo(0,312);
    let noise = 0;
    for (let x=0;x<=801;x+=2) {
      noise = noise*.91 + 3*Math.sin(8.4*x+n);
      const ridge = Math.sin(x*.014+n*2)*21 + Math.cos(x*.048+n*1.2)*7 + Math.sin(x*.199+n)*2;
      const rise = Math.abs(x-534)*(.24+.018*n);
      g.lineTo(x,Math.min(312,241+24*n+ridge+noise-rise));
    }
    g.lineTo(800,312);
    g.fillStyle = color; g.fill();
  });
  box(g,0,312,800,148,0,gradient(g,0,312,0,148,'#df8094','#6c4d86','#23365c'));
  for(let j=0;j<74;j++){
    const y=312+j*2;
    box(g,535+Math.sin(j*9)*22-j*.7,y,15+j*1.2,1.7,1,'#ffdfb675');
    box(g,420+330*Math.cos(j*8.7),y,20+j*.3,1,1,'#e097c765');
  }
  g.fillStyle='#141e3c';
  g.fill(new Path2D('M0 190Q100 252 180 298T380 370Q270 375 212 389L620 429L520 459H0ZM800 274L716 297L612 338L800 390Z'));
  for (let j=0;j<112;j++){
    const x=2.7*j,y=214+x*.44+Math.sin(j*.16)*7;
    const h=(1-x/307)*(48+Math.sin(j*19)*22);
    g.beginPath();
    g.moveTo(x-7,y+20);g.lineTo(x,y-h);g.lineTo(x+7,y+20);g.fill();
  }
  g.restore();
}

function gallery(g,w,h,en) {
  chrome(g,w,h,en?'Gallery':'图库',2,true);
  g.translate(18,82);
  panorama(g,w-36,h-101);
}

function files(g,w,h,en) {
  chrome(g,w,h,en?'Files':'文件',1);
  label(g,en?'On this device':'本机存储',31,127,32,ink,680);
  const zh=['图片','文档','下载','音乐'];
  const names=en?['Pictures','Documents','Downloads','Music']:zh;
  names.forEach((name,i)=>{
    const y=188+i*76;
    if(!i)box(g,17,y-33,w-34,65,16,'#d3eaff');
    icon(g,[2,1,7,5][i],53,y,44);
    label(g,name,94,y+8,23,ink);
    label(g,['86','32','19','7'][i],w-35,y+7,20,'#61718b',520,'right');
  });
}

function music(g,w,h,en) {
  box(g,1,1,w-2,h-2,31,gradient(g,0,0,w,h,'#293779','#152745','#142338'),'#ffffff95');
  icon(g,5,45,45,48);
  label(g,en?'Now playing':'正在播放',87,54,25);
  g.save();
  g.translate(28,102);
  panorama(g,130,125);
  g.restore();
  label(g,'Afterglow',192,132,30,white,640);
  label(g,'01  /  Blue Hour',192,166,21,'#b3bddc',500);
  box(g,194,202,w-228,6,3,'#ffffff46');
  box(g,194,202,91,6,3,ice);
  dot(g,285,205,7);
  for(let i=0;i<27;i++){
    const level=8+Math.sin(i*.49)**2*18+Math.cos(i*1.9)**2*20;
    box(g,31+i*7,286-level/2,4,level,2,ice);
  }
  dot(g,w-110,286,28,white);
  box(g,w-119,276,6,20,2,ink);
  box(g,w-107,276,6,20,2,ink);
  label(g,'›',w-48,297,44);
}

function phone(g,w,h,en,paired) {
  box(g,0,0,w,h,0,gradient(g,0,0,w,h,'#15396a','#102841','#132038'));
  glow(g,340,60,420,'#38cab577');
  label(g,'9:41',40,53,24);
  box(g,403,34,41,18,6,white);
  line(g,'M356 38q15 -16 30 0M363 45q8 -8 16 0M370 52h2',white,4);
  label(g,'OpalDesk',32,150,57,white,680);
  dot(g,46,204,8,'#60f7b9');
  label(g,paired?(en?'Companion':'随行连接'):(en?'Trackpad':'触控板'),72,213,27,white);
  box(g,25,270,w-50,584,36,'#c8edff0f','#e2f0ff44');
  if(paired) {
    [1,3,6].forEach((i,n)=>{
      const y=365+n*198;
      icon(g,i,102,y,74);
      label(g,(en?['Files','Clipboard','Alerts']:['文件传输','剪贴板','通知'])[n],170,y+10,32);
    });
  } else {
    for(let y=311;y<832;y+=33) for(let x=58;x<w-45;x+=33) dot(g,x,y,1.9,'#adf4ff4d');
    glow(g,240,545,210,'#60f4ff3c');
    line(g,'M213 488L220 598L245 574L274 621L294 609L266 563L302 558Z',ice,7);
  }
  for (let i=0;i<2;i++){
    const x=25+i*222;
    box(g,x,880,208,104,28,i?'#ffffff17':'#aae8ff2c','#ffffff35');
    label(g,(paired?['↙','↗']:(en?['Left','Right']:['左键','右键']))[i],x+104,944,28,white,500,'center');
  }
  box(g,155,h-32,170,9,5,white);
}

function companion(g,w,h,en) {
  wallpaper(g,w,h);
  box(g,27,27,w-54,h-54,30,'#081831ee','#d0ffff6b');
  icon(g,7,113,119,94);
  label(g,'OpalCast',195,139,62);
  dot(g,85,240,10,'#57e3bc');
  label(g,en?'Trusted device':'已信任设备',112,252,32,'#d6f9ff');
  const names=en?['Files','Clipboard','Notifications']:['文件传输','剪贴板','通知'];
  names.forEach((name,i)=>{
    const y=376+138*i;
    box(g,68,y-55,1288,109,19,'#ffffff12');
    icon(g,[1,3,6][i],143,y,66);
    label(g,name,219,y+12,38);
    label(g,'›',1288,y+11,51,ice);
  });
}

function transfer(g,w,h,en,kind) {
  box(g,1,1,w-2,h-2,36,'#effaff','#ffffff');
  const options={
    file:[1,'文件传输','Files','Blue Hour.jpg'],
    clip:[3,'剪贴板','Clipboard',en?'Afternoon review':'下午复盘'],
    notice:[6,'通知','Notifications',en?'Meeting starts at 2 PM':'下午 2 点 · 项目例会'],
  };
  const [i,zh,title,message] = options[kind];
  icon(g,i,100,h/2,112);
  label(g,en?title:zh,192,86,42,ink,650);
  label(g,message,192,143,33,'#435c7c',530);
  line(g,'M633 113l14 14l30 -34','#168981',9);
}

export function paintScreens(en,share,tier=1) {
  const closeup=tier>1 ? Math.min(2,tier+.25) : 1;
  return {
    desktop:canvas(1440,900,desktop,tier),
    companion:canvas(1440,900,(g,w,h)=>companion(g,w,h,en),tier),
    gallery:canvas(880,578,(g,w,h)=>gallery(g,w,h,en),closeup),
    files:canvas(475,487,(g,w,h)=>files(g,w,h,en),closeup),
    music:canvas(448,345,(g,w,h)=>music(g,w,h,en),closeup),
    phone:canvas(480,1040,(g,w,h)=>phone(g,w,h,en,false),tier),
    paired:canvas(480,1040,(g,w,h)=>phone(g,w,h,en,true),tier),
    transfer:canvas(730,220,(g,w,h)=>transfer(g,w,h,en,share),closeup),
  };
}

export function updateTransfer(surface,en,share) {
  transfer(surface.getContext('2d'),730,220,en,share);
}
