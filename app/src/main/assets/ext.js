(()=>{const A=null;
const dec=s=>new DOMParser().parseFromString(s,'text/html').documentElement.textContent;
const strip=s=>dec(s.replace(/<[^>]*>/g,' ')).replace(/\s+/g,' ').trim();
const UN={b:1,kb:1e3,mb:1e6,gb:1e9,tb:1e12,kib:1024,mib:1048576,gib:1073741824,tib:1099511627776};
function size(s){const m=/^\s*([\d.,]+)\s*([A-Za-z]*)\s*$/.exec(s||'');if(!m)return;const k=UN[(m[2]||'b').toLowerCase()];return k?Math.round(parseFloat(m[1].replace(/,/g,''))*k):undefined}
const fmt=b=>b==null?'?':b>=1e9?(b/1e9).toFixed(2)+' GB':Math.round(b/1e6)+' MB';
const toInt=s=>{const n=parseInt(String(s||'').replace(/,/g,''),10);return isFinite(n)?n:0};
const res=n=>/2160p|\b4k\b|\buhd\b/i.test(n)?'4K':/1080p/i.test(n)?'1080p':/720p/i.test(n)?'720p':/480p/i.test(n)?'480p':'';
const OK=/^(movies|tv|anime)$/;

// ---- exclude rules (same tags as the add-on) ----
const QR={'4k':/2160p|\b4k\b|\buhd\b/i,'1080p':/1080p/i,'720p':/720p/i,'480p':/480p|576p/i,'3d':/\b3d\b|half-?sbs|\bhsbs\b/i,cam:/\bcam(rip)?\b|hdcam|\bts\b|telesync|\btc\b|telecine|hdts/i,screener:/\bscr(eener)?\b|dvdscr/i,remux:/remux/i,other:/dvdrip|hdrip|bdrip|brrip|\bdvd\b|\bhdtv\b/i};
const KN=['4k','1080p','720p','480p','cam','screener','other'];
function tags(n){const t=new Set(Object.keys(QR).filter(k=>QR[k].test(n)));const hl=/\bhdr(10)?\+?/i.test(n),dv=/dolby[ ._-]?vision|\bdv\b/i.test(n);if(hl||dv)t.add('hdr');if(dv)t.add('dv');if(hl&&dv)t.add('dvhdr');if(!KN.some(k=>t.has(k)))t.add('unknown');return t}
let S={exclude:['3d','cam','screener'],sizeLimit:'',layers:['1','2'],maxResults:6,domain:'',cf:'',serverOn:false,url:''};
function loadSettings(){try{if(A)S=JSON.parse(A.getSettings());else{const x=JSON.parse(localStorage.getItem('efs')||'null');if(x)S={...S,...x}}}catch(e){}}
function visible(r){const t=tags(r.name);if(S.exclude.some(x=>t.has(x)))return false;const lim=size(S.sizeLimit);return!(lim&&!r.pack&&r.size&&r.size>lim)}

// ---- ext.ts port: result rows ("Season Packs" is the row's own sub-category label) ----
function parse(body,base,limit=60){
  if(!/<html|<body|<div|<table/i.test(body))throw new Error('Respons tidak dikenali');
  const out=[],b=base.replace(/\/+$/,''),at=body.search(/<table[^>]*search-table/i);
  if(at<0)return out;
  for(const row of body.slice(at).split(/<tr[\s>]/i).slice(1)){
    const link=/<a\s+href="([^"]+)"\s+class="torrent-title-link"[^>]*>([\s\S]*?)<\/a>/i.exec(row);
    const id=/search-magnet-btn[^>]*data-id="(\d+)"/i.exec(row)?.[1];
    if(!link||!id)continue;
    const name=strip(link[2]);if(!name)continue;
    const cell=l=>new RegExp(`add-block">${l}</span>\\s*<span([^>]*)>([\\s\\S]*?)</span>`,'i').exec(row);
    const cat=/\bin\s*<a[^>]*href="\/([a-z-]+)\/"/i.exec(row)?.[1];
    if(cat&&!OK.test(cat))continue;
    const flat=strip(row);
    const sub=/\bin\s+[A-Za-z]+\s*-\s*([A-Za-z0-9][A-Za-z0-9 ]*?)(?=\s+\d|\s*$)/i.exec(flat)?.[1]?.slice(0,28)||'';
    const pack=/season\s*packs?/i.test(sub)||/\bin\s+[A-Za-z]+\s*-\s*season\s*packs?\b/i.test(flat)||/\bin\s*<a[^>]*>[^<]*<\/a>\s*[-–]?\s*<a[^>]*>\s*season\s*packs?\s*<\/a>/i.test(row);
    out.push({name,id,cat,sub,pack,size:size(strip(cell('Size')?.[2]||'')),seeds:toInt(strip(cell('Seeds')?.[2]||'')),detail:b+dec(link[1])});
    if(out.length>=limit)break;
  }
  return out;
}
async function sha(s){const d=await crypto.subtle.digest('SHA-256',new TextEncoder().encode(s));return[...new Uint8Array(d)].map(x=>x.toString(16).padStart(2,'0')).join('')}
const base0=()=>(S.domain||(location.origin.startsWith('http')?location.origin:'https://ext.to')).replace(/\/+$/,'');
async function http(url,o={}){
  let r;try{r=await fetch(url,{credentials:'include',...o})}catch(e){throw new Error('cors')}
  const t=await r.text();
  if((r.status==403||r.status==503)&&/challenge-platform|cf-chl|just a moment/i.test(t))throw new Error('challenge');
  if(!r.ok)throw new Error('HTTP '+r.status);
  return t;
}
const MG={};
async function getMagnet(r){
  if(MG[r.id])return MG[r.id];
  const h=await http(r.detail),origin=new URL(r.detail).origin;
  const id=(/<a[^>]*detail-magnet-link[^>]*data-id="(\d+)"/i.exec(h)||/<a[^>]*data-id="(\d+)"[^>]*detail-magnet-link/i.exec(h)||[])[1];
  const sid=(/<meta\s+name="csrf-token"\s+content="([^"]*)"/i.exec(h)||/<meta\s+content="([^"]*)"\s+name="csrf-token"/i.exec(h)||[])[1];
  const pt=(/window\.pageToken\s*=\s*'([^']*)'/.exec(h)||[])[1];
  if(!id||!sid||!pt)throw new Error('Halaman detail tidak dikenali');
  const ts=Math.floor(Date.now()/1000);
  const body=new URLSearchParams({torrent_id:id,download_type:'magnet',timestamp:String(ts),hmac:await sha(`${id}|${ts}|${pt}`),sessid:sid}).toString();
  const a=await http(origin+'/ajax/getTorrentMagnet.php',{method:'POST',headers:{'Content-Type':'application/x-www-form-urlencoded'},body});
  let m='';try{m=String(JSON.parse(a).url||'')}catch(e){}
  if(!/^magnet:\?/.test(m))throw new Error('Magnet kosong');
  return MG[r.id]=m;
}
Object.assign(S,__SETTINGS__);
const out=o=>ExtOut.post(JSON.stringify(o)),html=document.documentElement.outerHTML;
if(/challenge-platform|cf-chl|<title>\s*just a moment/i.test(html)&&!/search-table/.test(html)){out({t:'challenge'});return}
if(!/\/browse\//.test(location.pathname))return;
const rows=parse(html,location.origin).filter(visible).sort((a,b)=>b.seeds-a.seeds);
window.__mg=i=>(window.__last=i,getMagnet(rows[i])).then(m=>window.__last===i&&out({t:'magnet',m})).catch(e=>out({t:'error',m:e.message}));
out({t:'rows',rows});})()