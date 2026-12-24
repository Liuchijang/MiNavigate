// node tools/band-sim/shake.mjs <repo root> vel: an even 12 m/s ride with uneven arrivals; counts steps that go backwards (must be 0).
import fs from 'fs'
const [root,vel]=[process.argv[2],process.argv[3]==='vel']
let src=fs.readFileSync(root+'/band/src/pages/index/index.ux','utf8').match(/<script>([\s\S]*?)<\/script>/)[1]
const proto=fs.readFileSync(root+'/band/src/common/protocol.js','utf8').replace(/export (const|function)/g,'$1')
src=src.replace(/import[\s\S]*?from '[^']+'\r?\n/g,'').replace('export default','globalThis.page =')
let now=1e6,timers=[],tid=1;const setT=(f,ms)=>{timers.push({id:tid,at:now+ms+Math.floor(rnd()*30),f});return tid++},clr=i=>{timers=timers.filter(t=>t.id!==i)}
let s=7;const rnd=()=>(s=(s*16807)%2147483647)/2147483647
const file={writeArrayBuffer(o){o.success()},delete(o){o.success()},readText(o){o.fail()},writeText(){},list(o){o.success({fileList:[]})}}
new Function('file','vibrator','brightness','Link','decodeBase64','setTimeout','clearTimeout','Date',proto+src)(file,{},{setKeepScreenOn(){}},class{open(){}send(){}},x=>x,setT,clr,Object.assign(function(){return new globalThis.Date(now)},{now:()=>now}))
const p={...page};Object.assign(p,JSON.parse(JSON.stringify(page.private)));p.onInit();p.onReady()
const ev=[];let t=0,last=0;while(t<60000){t+=rnd()<.35?60+rnd()*200:500;const at=Math.max(last,t+35+(rnd()<.25?rnd()*220:rnd()*30));last=at+1;ev.push({at:1e6+at,u:130+Math.round(.0021*t),v:9000-Math.round(.027*t)})}
let back=0,side=0,n=0,pu=null,pv=null,du=0,err=0
const look=()=>{const r=p.rider;if(!r)return;if(pv!==null){if(r.v>pv)back++;if(r.u<pu)side++;if(r.v!==pv||r.u!==pu)n++;err=Math.max(err,Math.abs(r.v-(9000-.027*(now-1e6))))}pu=r.u;pv=r.v}
while(ev.length){const e=ev[0],q=timers.slice().sort((a,b)=>a.at-b.at)[0];if(q&&q.at<=e.at){timers=timers.filter(x=>x!==q);now=q.at;q.f()}else{ev.shift();now=e.at;p.onFrame([2,'0.1',e.u,e.v,0,0].concat(vel?[2,-27]:[]))}look()}
console.log(`moves ${n}, backward ${back}, sideways back ${side}, worst error ${err.toFixed(1)} px`)
