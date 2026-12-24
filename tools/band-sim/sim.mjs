// node tools/band-sim/sim.mjs <repo root>: runs the band page's script with fake timers, files and link, and checks turns,
// patches and view changes. Run it before every band release; it cannot show how the band draws.
import fs from 'fs'
const root=process.argv[2]
let src=fs.readFileSync(root+'/band/src/pages/index/index.ux','utf8').match(/<script>([\s\S]*?)<\/script>/)[1]
const proto=fs.readFileSync(root+'/band/src/common/protocol.js','utf8').replace(/export (const|function)/g,'$1')
src=src.replace(/import[\s\S]*?from '[^']+'\n/g,'').replace('export default','globalThis.page =')
const AY=+src.match(/const ANCHOR_Y = (\d+)/)[1] // the rider's height on the screen
let now=1e6, timers=[], tid=1
const setT=(f,ms)=>{timers.push({id:tid,at:now+ms,f});return tid++}, clr=(i)=>{timers=timers.filter(t=>t.id!==i)}
const D={now:()=>now}; const files=new Set(), deleted=[]
const file={writeArrayBuffer(o){files.add(o.uri);o.success()},delete(o){files.delete(o.uri);deleted.push(o.uri)},readText(o){o.fail()},writeText(){},list(o){o.success({fileList:[]})}}
new Function('file','vibrator','brightness','Link','decodeBase64','setTimeout','clearTimeout','Date',proto+src)(file,{},{setKeepScreenOn(){}},class{open(){}send(m){log.push(m)}},x=>x,setT,clr,Object.assign(function(){return new globalThis.Date(now)},D))
const log=[]; const p={...page}; Object.assign(p,JSON.parse(JSON.stringify(page.private))); p.onInit(); p.onReady()
const adv=ms=>{const end=now+ms;for(;;){const t=timers.filter(t=>t.at<=end).sort((a,b)=>a.at-b.at)[0];if(!t)break;timers=timers.filter(x=>x!==t);now=t.at;t.f()}now=end}
const ok=(c,m)=>{if(!c){console.log('FAIL',m);process.exitCode=1}else console.log('ok  ',m)}
const b36=n=>n.toString(36), tile=(sp,u,v)=>p.onFrame([3,`${sp}.${b36(u)}.${b36(v)}`,0,1,'x']), pos=(sp,u,v)=>p.onFrame([2,sp,u,v,0,0])
const seen=(n,h)=>p['tiles'+n].filter(t=>t.top+p['y'+n]<h&&t.top+p['y'+n]+240>0).map(t=>t.id) // not those above the screen
const cover=n=>{ // screen fully covered by sheet n?
 for(let X=0;X<192;X+=31)for(let Y=0;Y<354;Y+=31)if(!p['tiles'+n].some(t=>t.left+p['x'+n]<=X&&X<t.left+p['x'+n]+240&&t.top+p['y'+n]<=Y&&Y<t.top+p['y'+n]+240))return false;return true}
for(const sp of ['0.1','9.1','i.1'])for(let u=-1;u<2;u++)for(let v=-1;v<3;v++)tile(sp,u,v)
p.dropTiles([]) ; pos('0.1',120,300); ok(p.view==='map'&&cover(0)&&p.cur===0,'start: map on sheet 0, screen covered')
{ok(p.veil===1,'covered until the first screen is there'); const k=seen(0,354); for(const x of k.slice(1))p.onTileShown(x,true); ok(p.veil===1,'still one missing'); p.onTileShown(k[0],true); ok(p.veil===0,'opens complete')}
p.onFrame([7,5,'0.1',100,310,26,52,'x']); ok(p.patches0.length===1&&p.patches0[0].left===100-p.base.tu*240,'patch placed')
pos('0.1',121,295); ok(p.patches0.length===1&&cover(0),'moving keeps the patch')
const deg=n=>parseFloat(JSON.parse(p['turn'+n]).rotate), shownNow=()=>p.opacity1===1&&(p.opacity0!==1||p.cur===1&&!p.swapping)?1:0
const spaceOn=n=>n===p.cur?p.base:p.swing.base, rad=sp=>parseInt(sp,36)*5*Math.PI/180
const onGrid=(sp,x,y)=>{const a=rad(sp);return[x*Math.cos(a)+y*Math.sin(a),-x*Math.sin(a)+y*Math.cos(a)]}
// Which place on sheet n is under a point of the screen, whether a tile is there, and where in the world that is.
const under=(n,X,Y)=>{const a=-deg(n)*Math.PI/180,x=X-96,y=Y-AY;return[x*Math.cos(a)-y*Math.sin(a)+96-p['x'+n],x*Math.sin(a)+y*Math.cos(a)+AY-p['y'+n]]}
const has=(n,X,Y)=>{const[x,y]=under(n,X,Y);return p['tiles'+n].some(t=>t.left<=x&&x<t.left+240&&t.top<=y&&y<t.top+240)}
const world=(n,X,Y)=>{const b=spaceOn(n),[x,y]=under(n,X,Y),u=x+b.tu*240,v=y+b.tv*240,a=rad(b.space);return[u*Math.cos(a)-v*Math.sin(a),u*Math.sin(a)+v*Math.cos(a)]}
{ // Riding along a road: the arrow on it and along it at every step, round corners and bends, no hole, one map turned at a time.
 const PX=2.2/10, norm=d=>((d%360)+540)%360-180 // pixels per decimetre
 // A road from pieces [metres, degrees turned over them], a point per 0.5 m.
 const road=(x,y,h,parts)=>{const o=[[x,y,h]];for(const [m,t] of parts)for(let i=0;i<m*2;i++){h+=t/(m*2);x+=Math.sin(h*Math.PI/180)*5*PX;y-=Math.cos(h*Math.PI/180)*5*PX;o.push([x,y,h])}return o}
 const drive=(name,parts,legs,opt={})=>{
  p.dropTiles(Object.keys(p.tileMeta)); p.onFrame([6]); adv(200)
  const R=road(54321000,29876000,0,parts), at=s=>R[Math.max(0,Math.min(R.length-1,Math.round(s/5)))], end=(R.length-1)*5
  const lean=(sp,s)=>{const o=norm(at(s)[2]-parseInt(sp,36)*5),a=Math.abs(o);return -(a>=9?a:Math.max(0,(a-3)*1.5))*(o<0?-1:1)}
  // Tiles as the phone sends them (TilePlanner.screen, leaning): all that come on screen on this leg and 20 m past it.
  legs.forEach(([from,sp],i)=>{if(opt.without===i)return;const to=(legs[i+1]||[end])[0]+200, seen=new Set();for(let s=from;s<=Math.min(end,to);s+=10){const q=onGrid(sp,at(s)[0],at(s)[1]),a=lean(sp,s)*Math.PI/180;for(let X=-20;X<=212;X+=58)for(let Y=-30;Y<=CLEAR+40;Y+=70){const dx=X-96,dy=Y-AY;seen.add(Math.floor((q[0]+dx*Math.cos(a)+dy*Math.sin(a))/240)+','+Math.floor((q[1]-dx*Math.sin(a)+dy*Math.cos(a))/240))}} for(const k of seen){const[a,b]=k.split(',');if(p.tileOrder.length<37)tile(sp,+a,+b)}})
  const send=(s,v)=>{const f=Math.max(0,Math.floor(s/40)-3),pts=[];let l=[0,0,0];for(let k=f;k<=Math.ceil(Math.min(end,s+Math.max(600,v*9))/40);k++){const q=at(k*40),r=[Math.round(q[0]),Math.round(q[1]),((Math.round(q[2])%360)+360)%360];pts.push(r[0]-l[0],r[1]-l[1],r[2]-l[2]);l=r} p.onFrame([9,Math.round(s),v,40,f,pts,legs.filter((x,i)=>!legs[i+1]||legs[i+1][0]>f*40)])}
  let off=0,tilt=0,holes=0,cells=0,fresh=0,both=0,back=0,jump=0,last=null,names=0,steps=0,slow=0; const v=80,t0=now
  const decode=()=>{for(const k of Object.keys(p.waiting))p.onTileShown(k,true)}
  send(0,v); for(const n of [0,1])for(const t of p['tiles'+n])p.onTileShown(t.id,true); adv(3000)
  for(let ms=3000;ms<end/v*1000-1500;ms+=20){adv(20); if(ms%500===0&&!(opt.silent&&ms>opt.silent))send((now-t0)*v/1000,v); if(ms%60===0)decode()
   {const c=p['tiles'+p.cur]; if(p.leanOf(p.rider.space)&&!p.swapping&&p.cur===p.wasCur)for(const t of c)if(!p.hadTiles.includes(t))fresh++; p.hadTiles=c.slice(); p.wasCur=p.cur}
   const n=shownNow(),w=world(n,96,AY),q=at(p.s); steps++
   off=Math.max(off,Math.hypot(w[0]-q[0],w[1]-q[1])); const mapUp=parseInt(spaceOn(n).space,36)*5-deg(n); const te=Math.abs(norm(q[2]-mapUp)); tilt=Math.max(tilt,te); names=Math.max(names,Math.abs(deg(n)))
   if(deg(0)&&deg(1)||p.opacity0===1&&p.opacity1===1&&p.swapping)both++
   if(last){const j=Math.hypot(w[0]-last[0],w[1]-last[1]);jump=Math.max(jump,j)} last=w; if(p.s<(p.lastS||0))back++; p.lastS=p.s; if(Math.abs(p.s-(now-t0)*v/1000)>15)slow++
   if(ms%100===0)for(let X=6;X<192;X+=30)for(let Y=6;Y<CLEAR;Y+=29){if(Y<96&&Math.hypot(96-X,96-Y)>98)continue;/* under the round glass */cells++;if(!has(n,X,Y))holes++}}
  if(opt.fresh!==undefined)ok(fresh<=opt.fresh,name+': '+fresh+' tiles decoded during the turn'); p.lastS=0; ok(off<=2.5,name+': arrow on the road, '+off.toFixed(1)+' px off at most'); ok(tilt<=(opt.tilt||9),name+': along it, '+tilt.toFixed(0)+' degrees off at most, names lean '+names.toFixed(0)); ok(!both,name+': one map turned at a time'); ok(holes/cells<=(opt.holes||0),name+': '+(100*holes/cells).toFixed(1)+' % without a tile')
  ok(!back&&jump<=4.5&&!slow,name+': even, '+jump.toFixed(1)+' px per step at most'+(slow?', '+slow+' steps off the pace':''))}
 const CLEAR=354
 drive('straight',[[150,0]],[[0,'0.1']])
 { const parts=[[60,0],[15,90],[70,0],[40,-35],[60,0]],legs=[[0,'0.1'],[750,'i.1'],[1700,'b.1']],trace=(short)=>{
   p.dropTiles(Object.keys(p.tileMeta)); p.onFrame([6]); p.up=null; adv(3000)
   const R=road(54321000,29876000,0,parts),end=(R.length-1)*5,at=s=>R[Math.max(0,Math.min(R.length-1,Math.round(s/5)))]
   for(const[from,sp]of legs)for(let s=Math.max(0,from-100);s<from+900&&s<end;s+=200){const q=onGrid(sp,at(s)[0],at(s)[1]);for(let a=-1;a<2;a++)for(let b=-1;b<1;b++)if(p.tileOrder.length<37)tile(sp,Math.floor(q[0]/240)+a,Math.floor(q[1]/240)+b)}
   const full=(s,v,sec)=>{const f=Math.max(0,Math.floor(s/40)-3),pts=[];let l=[0,0,0];const to=Math.ceil(Math.min(end,s+Math.max(600,v*sec))/40);for(let k=f;k<=to;k++){const q=at(k*40),r=[Math.round(q[0]),Math.round(q[1]),((Math.round(q[2])%360)+360)%360];pts.push(r[0]-l[0],r[1]-l[1],r[2]-l[2]);l=r}p.onFrame([9,Math.round(s),v,40,f,pts,legs.filter((x,i)=>x[0]<=to*40&&(!legs[i+1]||legs[i+1][0]>f*40))])}
   const out=[]; for(let ms=0;ms<end/80*1000;ms+=20){const s=ms*0.08; if(ms%2000===0){if(!short)full(s,80,9);else if(ms%14000===0)full(s,80,24);else p.onFrame([10,Math.round(s),80])}
    adv(20); if(ms%60===0)for(const k of Object.keys(p.waiting))p.onTileShown(k,true); const n=shownNow(); out.push([spaceOn(n).space,p['x'+n]-0,p['y'+n]-0,p['turn'+n]].join())} return out}
  const a=trace(false),b=trace(true); let d=0; a.forEach((x,i)=>{if(x!==b[i])d++}); ok(a.length===b.length&&d===0&&new Set(a).size>300,'short road frames draw the same ride: '+d+' of '+a.length+' steps differ, '+new Set(a).size+' places')
  p.road=null; p.onFrame([6]); p.onFrame([10,100,80]); ok(!p.way,'a short frame without a road does nothing') }
 drive('right angle',[[60,0],[15,90],[60,0]],[[0,'0.1'],[750,'i.1']])
 drive('sharp left',[[60,0],[15,-120],[60,0]],[[0,'0.1'],[750,'1c.1']])
 drive('bend',[[30,0],[80,60],[40,0]],[[0,'2.1'],[560,'6.1'],[1000,'a.1']])
 drive('there and back',[[50,0],[15,90],[12,0],[15,-90],[50,0]],[[0,'0.1'],[650,'i.1'],[920,'0.1']])
 drive('no news round a corner',[[60,0],[15,90],[60,0]],[[0,'0.1'],[750,'i.1']],{silent:7500})
 drive('tiles of the next street missing',[[60,0],[15,90],[60,0]],[[0,'0.1'],[750,'i.1']],{without:1,holes:1})
 { // The next street is decoded ahead, one picture at a time, only slivers under the round glass; the same elements are used later.
  p.dropTiles(Object.keys(p.tileMeta)); p.onFrame([6]); adv(200); for(const sp of ['a.2','s.2'])for(let u=-2;u<2;u++)for(let v=-2;v<2;v++)tile(sp,u,v)
  // Round the world's corner, where every grid is near its own.
  const near=(s,x)=>{const pts=[0,x,0];for(let k=1;k<30;k++)pts.push(0,-9,k===20?90:0);pts[2]=50;p.onFrame([9,s,70,40,0,pts,[[0,'a.2'],[400,'s.2']]])}
  near(10,60); adv(500); near(80,60); adv(100); const o=1-p.cur; let most=0,b4=p['tiles'+o].length; for(let i=0;i<50;i++){adv(60); const c=p['tiles'+o].length; most=Math.max(most,c-b4); b4=c}
  const sl=p['tiles'+o].map(t=>[t.left+p['x'+o]+240,t.top+p['y'+o]+240]), shy=sl.every(([x,y])=>x>0&&y>0&&Math.hypot(96-x,96-y)>98), own=sl.every((a,i)=>!sl.some((b,j)=>j!==i&&b[0]>=a[0]&&b[1]>=a[1]))
  ok(b4>=2&&most===1&&shy&&own&&!p.swapping&&p['opacity'+o]===1,'decodes '+b4+' pictures ahead, one at a time, out of sight'); const el=p['tiles'+o].slice()
  const had=p.patchList.length; p.follow(0); p.way.legs=[[0,'s.2']]; p.follow(5000); p.moveMap(); const mid=p.swapping; if(mid){p.onFrame([7,77,'s.2',100,310,26,52,'x']); ok(p.patchList.length===had,'a patch waits for the end of the turn')} for(const k of Object.keys(p.waiting))p.onTileShown(k,true); adv(600) // Longer, and the rider leaves this grid the wrong way.
  ok(el.some(t=>p['tiles'+p.cur].includes(t)),'same elements'); ok(!p.swing&&p.pre===null&&!p.peeking&&(!mid||p.patchList.some(q=>q.id==='p77')),'and all settled'); p.onFrame([6]); ok(p.pre===null&&!p.way,'text view forgets it')}
 { // The banner waits for the end of a turn, at most 1.5 s, and never without one.
  p.onFrame([6]); const go=(t)=>{const pts=[54321000,29876000,0];for(let k=1;k<30;k++)pts.push(0,-9,0);p.onFrame([9,100,80,40,0,pts,[[0,'0.1']]]);p.turnedAt=t}
  const nav=(k,d)=>p.onObject({t:'nav',k:k,m:2,d:d,st:'S'+k,rd:900,rt:60,v:0})
  go(0); nav(61,300); ok(p.street==='S61','banner at once on a straight'); go(now); nav(62,200); ok(p.street==='S61','it waits during a turn'); adv(500); ok(p.street==='S62','and comes after it')
  const T=setT(function f(){p.turnedAt=now;if(now<t9)setT(f,50)},1),t9=now+4000; adv(60); nav(63,100); adv(1300); ok(p.street==='S62','still turning'); adv(500); ok(p.street==='S63','late by 1.5 s at most'); adv(3000)
  p.turnedAt=now; nav(64,50); p.onFrame([6]); adv(400); ok(p.street==='S64','text view does not wait')}
 { // Stops where the rider stops, a new route takes over, text and back.
  const go=(s,v,sp)=>{const pts=[54321000,29876000-Math.round(0),0];for(let k=1;k<30;k++)pts.push(0,-9,0);p.onFrame([9,s,v,40,0,pts,[[0,sp]]])}
  p.onFrame([6]); go(100,80,'0.1'); adv(3000); go(340,0,'0.1'); adv(3000); const s=p.s; adv(3000); ok(Math.abs(s-340)<=25&&p.s===s&&!p.glideTimer,'stands still, and rests'); go(900,80,'0.1'); ok(p.s===900,'a jump is not glided')
  go(100,80,'0.2'); ok(p.s===100,'a new route starts anew'); adv(3000); ok(p.rider.space==='0.2'&&!p.swapping,'on its own tiles'); p.onFrame([6]); ok(!p.way&&!p.glideTimer&&p.view==='card','text stops it'); pos('9.1',130,310); adv(3000); ok(!p.way&&p.rider.space==='9.1'&&deg(p.cur)===0,'and without a route the map is upright')}
}
{ // Without a route the map turns by itself, by the short way, and the old one gives way halfway.
 p.dropTiles(Object.keys(p.tileMeta)); p.onFrame([6]); adv(100)
 for(const sp of ['0.1','9.1','i.1'])for(let u=-1;u<2;u++)for(let v=-1;v<3;v++)tile(sp,u,v)
 pos('0.1',130,310); adv(2600); pos('9.1',130,310); const seen=[]; for(let i=0;i<40;i++){for(const k of Object.keys(p.waiting))p.onTileShown(k,true); adv(30); seen.push(Math.abs(deg(shownNow())))} ok(Math.max(...seen)<=26&&!p.swapping&&deg(p.cur)===0,'45 degrees: leans '+Math.max(...seen).toFixed(0)+' at most, then upright')}
pos('9.1',130,310); adv(2300); ok(!p.swapping&&cover(p.cur),'picture that never reports: map shows anyway')
pos('i.1',130,310); adv(100); pos('0.1',130,310); ok(cover(p.cur),'second turn during a turn'); adv(3200); ok(!p.swapping&&cover(p.cur)&&p['tiles'+(1-p.cur)].length===0,'settles')
p.onFrame([6]); pos('9.1',130,310); ok(p.cur===0&&p.opacity0===1&&p.opacity1===0&&cover(0)&&p.veil===1,'text and back'); adv(2600); ok(p.veil===0,'opens anyway after a while')
for(let i=10;i<40;i++)p.onFrame([7,i,'9.1',100,300-i,26,52,'x']); ok(p.patchList.length===14&&p.patches0.length===14,'14 patches kept')
{ // Tiles must be in the template before they scroll in, and stay there without being placed again too often.
 const early=[]; let bases=0,b0=null; for(let v=-20;v<3;v++)for(let u=0;u<2;u++)tile('5.1',u,v)
 pos('5.1',130,300); adv(3000); p.dropTiles=()=>{}
 for(let v=300;v>-1500;v-=10){pos('5.1',130,v); adv(500); if(p.base!==b0){bases++;b0=p.base} for(const t of p['tiles'+p.cur])if(!early.some(e=>e.id===t.id))early.push({id:t.id,y:t.top+p['y'+p.cur]+240})}
 const late=early.slice(8).filter(e=>e.y>0); ok(early.length>8&&late.length===0,'tiles load before they show ('+early.length+', late '+late.length+')'); ok(bases<=4,'sheet laid out '+bases+' times in 1800 px'); delete p.dropTiles; p.dropTiles=page.dropTiles}
{ // 10 px per 500 ms must come out as small even steps, and stop when positions do.
 let worst=0,last=null; const at=()=>p.base.tv*240-p['y'+p.cur]
 pos('9.1',130,300); adv(500); for(let i=1;i<9;i++){p.onFrame([2,'9.1',130,300-10*i,0,0,0,-20]); for(let k=0;k<50;k++){adv(10); const y=at(); if(i>2&&last!==null)worst=Math.max(worst,Math.abs(y-last)); last=y}}
 ok(worst>0&&worst<=3,'glides in steps of at most 3 px ('+worst+')')
 adv(5000); ok(Math.abs(at()+AY-220)<=36,'stops soon after the last position'); ok(!p.glideTimer,'and rests')
 pos('9.1',130,20); ok(p.rider.v===20,'a jump is not glided'); pos('9.1',130,20); adv(100); p.onFrame([6]); ok(!p.glideTimer,'text stops it'); pos('9.1',130,300)}
{ // A lost link: the map goes on as long as the phone allows, over tiles that join in time, and the distance counts down.
 p.onFrame([6]); for(let v=-20;v<3;v++)for(let u=0;u<2;u++)tile('6.1',u,v)
 p.onObject({t:'nav',k:7,m:2,d:300,st:'X',rd:900,rt:60,v:80}); p.onFrame([2,'6.1',130,300,0,0,0,-18,6000]); adv(5000)
 const y=p.base.tv*240-p['y'+p.cur]+AY; ok(Math.abs(y-(300-90))<=12,'glides on for 5 s without news ('+Math.round(300-y)+' of 90 px)'); ok(cover(p.cur),'and stays covered')
 ok(p.view==='map'&&Math.abs(parseInt(p.distValue)-260)<=10,'distance counts down ('+p.distValue+')')
 p.onFrame([1,7,200,800,50,{},0]); adv(4000); ok(p.distValue==='200','stands still at speed 0')
 p.onFrame([1,7,20,700,50,{},80]); adv(9000); ok(p.distValue==='0','never below 0'); p.onFrame([1,7,-1,700,50,{m:'0',st:'...'},80]); adv(3000); ok(p.distValue==='','no distance while looking for a route')}
{ // The banner follows the map's style, also when it changes during a ride.
 p.onObject({t:'nav',k:8,m:2,d:300,st:'X',rd:900,rt:60,v:0}); pos('s.2',141,276); const look=()=>[p.panelSrc,p.arrowSrc,p.ink,p.clockSrc,p.riderSrc].join(' ')
 p.onLook('vi','normal'); adv(2600); ok(look()==='/common/panel_l.png /common/l/l2.png #101215 /common/clock_l.png /common/rider_l.png','light map, light banner ('+look()+')')
 p.onLook('vi','dark'); adv(2600); ok(look()==='/common/panel.png /common/m/m2.png #ffffff /common/clock.png /common/rider.png','and back'); p.words=undefined; p.setLanguage('en')}
pos('i.1',130,310); adv(100); p.onObject({t:'end'}); const left=files.size; adv(75000); ok(files.size<=Math.max(0,left-150),'files go steadily'); adv(100000)
ok(p.tiles0.length+p.tiles1.length+p.patches0.length+p.patches1.length===0&&files.size===0,'end: nothing shown, no files left ('+files.size+')')
{ // A ride starts: the waiting screen stays until the map is complete; in the text view, or without news, the text comes.
 const nav=()=>p.onObject({t:'nav',k:9,m:2,d:300,st:'X',rd:900,rt:60,v:0}), wait=()=>p.begin||(p.view==='card'&&p.idle), end=()=>{p.onObject({t:'end'});adv(9000)}
 end(); nav(); adv(300); ok(wait(),'start: waiting screen'); pos('2.1',130,300); adv(1500); ok(wait()&&p.view==='map','still there while tiles come')
 for(let u=-1;u<3;u++)for(let v=-1;v<3;v++)tile('2.1',u,v); for(const k of seen(0,354))p.onTileShown(k,true); ok(!wait()&&p.veil===0&&p.view==='map','map complete: it shows')
 end(); ok(wait(),'end: waiting screen'); nav(); p.onFrame([6]); ok(!wait()&&p.view==='card','text view at once')
 end(); nav(); adv(3100); ok(!wait()&&p.view==='card','no map, no word: text view'); end(); nav(); pos('3.1',130,300); adv(5100); ok(!wait(),'tiles never come: opens anyway'); end(); ok(p.idleHint===p.words.idle,'hint back')}
