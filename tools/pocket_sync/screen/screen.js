"use strict";
const el = id => document.getElementById(id);
const colors = {radio: "#7ae2ad", pocket: "#75cbfa"};
const labels = {radio: "Fixed receiver", pocket: "Pocket station"};
const count = n => Number.isFinite(n) ? n.toLocaleString() : "—";
const date = t => Number.isFinite(t) ? new Date(t * 1000).toLocaleString() : "Unavailable";
const tick = t => new Date(t * 1000).toLocaleTimeString([], {hour: "numeric", minute: "2-digit"});
const shortDate = t => new Date(t * 1000).toLocaleDateString([], {month: "short", day: "numeric"});
const fmt = (v, unit) => Number.isFinite(v) ? v + " " + unit : "Unreported";
const text = (id, value) => {el(id).textContent = value;};
let snapshot, paused = false, timer, pending, updateNumber = 0, lastEventList = "", lastGroups = "";
let until = null;
let handsetChecked=0, handsetRequest;
const spans = {"15m":900,"1h":3600,"6h":21600,"24h":86400,"7d":604800};
function age(stamp, now) {
  if (!Number.isFinite(stamp)) return "No verified records";
  const seconds = Math.max(0, Math.floor(now - stamp));
  if (seconds < 60) return seconds + " s ago";
  if (seconds < 3600) return Math.floor(seconds / 60) + " min ago";
  if (seconds < 86400) return Math.floor(seconds / 3600) + " h ago";
  return Math.floor(seconds / 86400) + " d ago";
}
function message(value, warning = false) {
  text("connection", value);
  el("connection").dataset.error = warning ? "yes" : "no";
}
function node(tag, value, klass) {
  const out = document.createElement(tag);
  if (value !== undefined) out.textContent = value;
  if (klass) out.className = klass;
  return out;
}
function canvasPlot(id, render) {
  const canvas = el(id), w = canvas.clientWidth, h = canvas.clientHeight;
  if (!w || !h) return;
  const scale = Math.min(devicePixelRatio || 1, 3);
  canvas.width = Math.round(w * scale); canvas.height = Math.round(h * scale);
  const c = canvas.getContext("2d");
  c.setTransform(scale, 0, 0, scale, 0, 0);
  c.font = "10px monospace";
  render(c, w, h);
}
function grid(c, w, h, left, bottom, top, low, high, dp) {
  const plotH = h - bottom - top;
  for (let j = 0; j <= 2; j++) {
    const y = top + plotH * j / 2;
    c.strokeStyle = "#314047"; c.beginPath(); c.moveTo(left, y); c.lineTo(w, y); c.stroke();
    c.fillStyle = "#bac8c3"; c.fillText((high + (low-high)*j/2).toFixed(dp), 0, y + 3);
  }
}
function charts() {
  const s = snapshot;
  if (!s) return;
  canvasPlot("activity",(c,w,h) => {
    const max = Math.max(2,...s.buckets.radio.map((v,i) => v+s.buckets.pocket[i]));
    const axisMax = 2*Math.ceil(max/2), left=36, top=8, bottom=7;
    grid(c,w,h,left,bottom,top,0,axisMax,0);
    const dx = (w-left)/s.buckets.radio.length;
    for(let i=0;i<s.buckets.radio.length;i++) {
      let y=h-bottom;
      for(const src of ["radio","pocket"]) {
        const height=(h-bottom-top)*s.buckets[src][i]/axisMax;
        if (height > 0) {y-=height; c.fillStyle=colors[src]; c.fillRect(left+dx*i,y,Math.max(1,dx-1),height);}
      }
    }
  });
  canvasPlot("signal",(c,w,h) => {
    const dots=s.signals.filter(v=>Number.isFinite(v.rssi));
    if (!dots.length) {c.fillStyle="#b4c2be";c.fillText("No measured RSSI in this window",4,h/2);return;}
    const min=Math.floor(Math.min(...dots.map(v=>v.rssi))/10)*10;
    const max=Math.max(min+10,Math.ceil(Math.max(...dots.map(v=>v.rssi))/10)*10);
    const left=35, top=8, bottom=7, dx=w-left-6, dy=h-top-bottom;
    grid(c,w,h,left,bottom,top,min,max,0);
    for(const v of dots) {
      const x=left+3+(v.time-s.start)/Math.max(1,s.end-s.start)*dx;
      const y=top+(max-v.rssi)/(max-min)*dy;
      c.fillStyle=colors[v.source];
      if(v.source==="pocket") c.fillRect(x-2.5,y-2.5,5,5);
      else {c.beginPath();c.arc(x,y,2.4,0,2*Math.PI);c.fill();}
    }
  });
}
function detail(r) {
  const items = [
    ["Source",labels[r.source]],["Record type",r.kind],["Origin / recorded node",r.node||"Unspecified"],["Receiving radio",r.receiver||"Unspecified"],
    ["Observed",date(r.time)],["Measurement time",date(r.measurement_time)],["Ingested by MeshDeck",date(r.ingested)],
    ["Receiving-link RSSI",fmt(r.rssi,"dBm")],["Receiving-link SNR",fmt(r.snr,"dB")],
    ["Packet ID",r.packet_id??"Unreported"],["Path evidence",(r.path||"unknown").replaceAll("_"," ")],
    ["Hop start / remaining",(r.hop_start??"—")+" / "+(r.hop_limit??"—")],["Relay byte / next-hop byte",(r.relay??"—")+" / "+(r.next_hop??"—")],
    ["Receiver GPS",r.paired ? "Linked receiver fix" : r.source==="pocket" && r.kind==="position" ? "Receiver position record" : "No linked fix"],
    ["Receiver fix accuracy",fmt(r.accuracy,"m")]
  ];
  el("evidence").replaceChildren(...items.map(([k,v]) => {
    const div=node("div",undefined,"fact");div.append(node("span",k),node("span",v,"detailval"));return div;
  }));
  if (!el("detail").open) el("detail").showModal();
}
function events(s) {
  const key=JSON.stringify(s.events);
  if(key===lastEventList)return;
  lastEventList=key;
  const buttons=s.events.map(r=>{
    const btn=node("button",undefined,"event");btn.type="button";
    const when=node("time",tick(r.time));when.title=date(r.time);
    const label=node("span");
    label.append(node("strong",r.kind==="position"&&r.source==="pocket"?"Receiver GPS fix":r.kind),
      node("small",labels[r.source]+" · "+(r.node||"Origin unreported")));
    const val=node("span",Number.isFinite(r.rssi)?r.rssi+" dBm":"Details","signalval "+r.source);
    btn.append(when,label,val);btn.addEventListener("click",()=>detail(r));return btn;
  });
  el("events").replaceChildren(...(buttons.length?buttons:[node("p","No station observations in this selection.","empty")]));
}
function archive(s) {
  el("archivePanel").hidden=s.source==="radio";
  const a=s.archive;
  text("archiveTotal",count(a.records));
  text("archiveCaption",count(a.sessions)+" surveys completed in this window"+(a.pending?" · "+a.pending+" pending summaries":""));
  const key=JSON.stringify(a.groups);
  if(key===lastGroups)return;
  lastGroups=key;
  const sorted=Object.entries(a.groups).sort((l,r)=>r[1].records-l[1].records);
  const rows=sorted.map(([name,stats])=>{
    const line=node("div",undefined,"archive-row"), item=node("details");
    const description=stats.rssi_count
      ? count(stats.rssi_count)+" rows with measured RSSI, "+stats.rssi_min+" to "+stats.rssi_max+" dBm."
      : "Count of archived records in this class.";
    item.append(node("summary",name),node("small",description));
    const bar=node("meter");bar.min=0;bar.max=Math.max(1,a.records);bar.value=stats.records;bar.setAttribute("aria-label",name+" share of journal rows");
    line.append(item,bar,node("output",count(stats.records)));return line;
  });
  el("archiveGroups").replaceChildren(...(rows.length?rows:[node("p","Choose Pocket history to see earlier phone surveys.","empty")]));
}
async function handset(s) {
  const panel=el("handsetPanel");
  panel.hidden=s.source==="radio"||s.history||s.window==="all"||s.window==="7d";
  if(panel.hidden || handsetRequest || Date.now()-handsetChecked<9000)return;
  handsetChecked=Date.now();
  const request=new AbortController();handsetRequest=request;
  const timeout=setTimeout(()=>request.abort(),9000);
  try {
    const response=await fetch("/api/handset",{cache:"no-store",signal:request.signal});
    if(!response.ok)throw Error();
    const h=await response.json();
    if(h.result!=="available")throw Error();
    if(paused||panel.hidden||document.hidden)return;
    const open=h.field_runs+h.receiver_runs;
    const rows=Object.entries(h.groups).sort((a,b)=>b[1].records-a[1].records);
    text("handsetHealth",!open?"No open recording · checked "+tick(h.checked):
      open+" open recording"+(open===1?"":"s")+" · journal rows in the past minute · "+tick(h.checked));
    const lines=rows.map(([name,g])=>{
      const line=node("div",undefined,"live-row"), label=node("span"), suffix=Number.isFinite(g.min)?" · "+g.min+" to "+g.max+" dBm":"";
      label.append(node("strong",name),node("small",age(g.last,h.checked)+suffix));
      line.append(label,node("output",count(g.records)));return line;
    });
    el("handsetGroups").replaceChildren(...lines);
    if(open&&!rows.length)el("handsetGroups").append(node("p","No recent durable measurements.","empty"));
  } catch {
    if(!paused&&!panel.hidden&&!document.hidden){
      text("handsetHealth","Live handset check unavailable. Saved survey history is available below.");
      el("handsetGroups").replaceChildren();
    }
  } finally {
    clearTimeout(timeout);handsetRequest=null;
  }
}
function display(s) {
  snapshot=s; const total=Object.values(s.totals).reduce((a,b)=>a+b,0);
  text("stamp",s.history?"History ending "+date(s.end):"Station checked "+date(s.generated));
  el("earlier").disabled=!spans[s.window]||s.start<1;
  el("later").disabled=el("latest").disabled=!s.history;
  text("total",count(total));text("scope",Object.entries(s.totals).map(([k,v])=>labels[k]+" "+count(v)).join(" · "));
  const axis=t=>s.end-s.start>=86400||s.history?shortDate(t)+" "+tick(t):tick(t);
  text("start",axis(s.start));text("end",axis(s.end));
  const recent=Number.isFinite(s.newest.radio)&&s.generated-s.newest.radio<=60;
  text("radioState",recent?"Recent reception":s.newest.radio?"Last recorded reception":"No recorded reception");
  text("radioAge",age(s.newest.radio,s.generated));
  text("pocketState",s.newest.pocket?"Archived surveys":"Awaiting survey export");
  text("pocketAge","Last station row · "+age(s.newest.pocket,s.generated));
  document.querySelectorAll("[data-source]").forEach(b=>b.setAttribute("aria-pressed",String(s.source===b.dataset.source)));
  const values=s.signals.map(r=>r.rssi).filter(Number.isFinite);
  text("signalSummary",count(values.length)+" plotted samples · up to 96 latest per source");
  text("signalRange",values.length?"Measured range "+Math.min(...values)+" to "+Math.max(...values)+" dBm. Each point is one receiving-link sample.":"No RSSI available for this selection.");
  el("signal").setAttribute("aria-label",el("signalRange").textContent);
  el("activity").setAttribute("aria-label","Observation counts over 48 time bins. "+el("scope").textContent);
  text("listSummary","Showing "+count(s.events.length)+" of "+count(total)+" station observations, newest first.");
  const status=s.sync;
  const success=status.last_success?new Date(status.last_success).toLocaleString():"Awaiting verification";
  text("syncTime",(status.result||"Awaiting sync")+" · Last successful check "+success);
  text("numArchives",count(status.archives_verified));text("numPackets",count(status.packets));text("numFixes",count(status.positions));
  events(s);archive(s);charts();handset(s);
}
async function refresh() {
  clearTimeout(timer);
  if(paused||document.hidden)return;
  const id=++updateNumber;
  pending?.abort(); const request=new AbortController();pending=request;
  const timeout=setTimeout(()=>request.abort(),15000);
  const params=new URLSearchParams({source:el("source").value,window:el("window").value});
  if(until!==null)params.set("until",String(until));
  try{
    const result=await fetch("/api/activity?"+params,{cache:"no-store",signal:request.signal});
    if(!result.ok)throw Error(String(result.status));
    const obj=await result.json();if(id!==updateNumber)return;
    display(obj);message(obj.history?"Historical window":"Connected");
  }catch(e){
    if(id===updateNumber) message(snapshot?"Disconnected · last view held":"Station unavailable",true);
  }finally{
    clearTimeout(timeout);
    if(id===updateNumber&&!paused&&!document.hidden&&(until===null||!snapshot||snapshot.end!==until))timer=setTimeout(refresh,["7d","all"].includes(el("window").value)?15000:5000);
  }
}
function hold(){
  ++updateNumber;clearTimeout(timer);pending?.abort();handsetRequest?.abort();handsetChecked=0;
}
function change(){
  if(paused){paused=false;text("pause","Pause view");}
  message("Updating");refresh();
}
el("source").addEventListener("change",change);
el("window").addEventListener("change",()=>{if(el("window").value==="all")until=null;change();});
el("pocketHistory").addEventListener("click",()=>{until=null;el("source").value="pocket";el("window").value="all";change();});
el("earlier").addEventListener("click",()=>{if(snapshot&&spans[snapshot.window]){until=Math.floor(snapshot.start);change();}});
el("later").addEventListener("click",()=>{
  if(!snapshot||until===null)return;
  const candidate=until+spans[snapshot.window];
  until=candidate>=Date.now()/1000-5?null:candidate;change();
});
el("latest").addEventListener("click",()=>{until=null;change();});
document.querySelectorAll("[data-source]").forEach(b=>b.addEventListener("click",()=>{
  el("source").value=el("source").value===b.dataset.source?"all":b.dataset.source;change();
}));
el("pause").addEventListener("click",()=>{
  paused=!paused;
  if(paused){hold();text("pause","Resume view");message("Paused · view held");}
  else{text("pause","Pause view");refresh();}
});
document.addEventListener("visibilitychange",()=>{if(document.hidden)hold();else refresh();});
new ResizeObserver(charts).observe(el("activity"));
refresh();
