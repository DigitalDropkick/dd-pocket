// Exercise the provisioned viewer with headless Chrome. Captures are operator-local and private.
import assert from "node:assert/strict";
import {spawn} from "node:child_process";
import {once} from "node:events";
import fs from "node:fs/promises";
import os from "node:os";
import path from "node:path";

const [target, output] = process.argv.slice(2);
if (!target || !output) throw Error("Usage: node pocket_field_browser.mjs <field-url> <private-output-directory>");
const sleep = ms=>new Promise(resolve=>setTimeout(resolve,ms));
const profile=await fs.mkdtemp(path.join(os.tmpdir(),"pocket-field-browser-"));
const chrome=spawn(process.env.CHROME_BIN||"google-chrome",["--headless=new","--disable-gpu","--no-first-run","--disable-extensions","--disable-background-networking","--disable-dev-shm-usage","--remote-debugging-port=0","--user-data-dir="+profile,"about:blank"],{stdio:"ignore"});
let ws;
try {
  let port;
  for(let n=0;n<100&&!port;n++){
    if(chrome.exitCode!==null)throw Error("Browser exited");
    try{port=(await fs.readFile(path.join(profile,"DevToolsActivePort"),"utf8")).split("\n")[0];}catch{await sleep(100);}
  }
  const tabs=await(await fetch("http://localhost:"+port+"/json/list")).json();
  ws=new WebSocket(tabs.find(x=>x.type==="page").webSocketDebuggerUrl);
  await once(ws,"open");
  let seq=0;
  const pending=new Map(),errors=[];
  ws.addEventListener("message",e=>{
    const m=JSON.parse(e.data);
    if(m.method==="Runtime.exceptionThrown")errors.push(m.params.exceptionDetails.text);
    const waiter=pending.get(m.id);
    if(waiter){pending.delete(m.id);m.error?waiter[1](Error(m.error.message)):waiter[0](m.result);}
  });
  const call=(method,params={})=>new Promise((resolve,reject)=>{const id=++seq;pending.set(id,[resolve,reject]);ws.send(JSON.stringify({id,method,params}));});
  const evaluate=async expr=>{
    const r=await call("Runtime.evaluate",{expression:expr,returnByValue:true});
    if(r.exceptionDetails)throw Error(r.exceptionDetails.text);return r.result.value;
  };
  const wait=async expr=>{for(let i=0;i<120;i++){if(await evaluate(expr))return;await sleep(150);}throw Error("Timed out waiting for "+expr);};
  const click=id=>evaluate('document.querySelector('+JSON.stringify(id)+').click()');
  const capture=async name=>{
    const r=await call("Page.captureScreenshot",{format:"png",fromSurface:true});
    await fs.writeFile(path.join(output,name),Buffer.from(r.data,"base64"),{mode:0o600});
  };
  await call("Page.enable");await call("Runtime.enable");
  await call("Emulation.setDeviceMetricsOverride",{width:412,height:890,deviceScaleFactor:1.4,mobile:true});
  await call("Page.navigate",{url:target});
  await wait('document.querySelector("#connection")?.textContent==="Connected"');
  assert(await evaluate('document.documentElement.scrollWidth<=window.innerWidth'));
  assert(await evaluate('document.querySelector("#activity").width>350'));
  await capture("field-live-mobile.png");
  await wait('document.querySelector("#handsetHealth").textContent.includes("open recording") || document.querySelector("#handsetHealth").textContent.includes("No open recording")');
  await evaluate('document.querySelector("#handsetPanel").scrollIntoView()');await capture("field-handset-live-mobile.png");
  await click("#earlier");
  await wait('document.querySelector("#connection").textContent==="Historical window"');
  assert(await evaluate('!document.querySelector("#latest").disabled'));
  await click("#latest");await wait('document.querySelector("#connection").textContent==="Connected"');
  await click("#pocketHistory");
  await wait('document.querySelector("#connection").textContent==="Connected" && document.querySelectorAll(".event").length>0 && Number(document.querySelector("#archiveTotal").textContent.replaceAll(",",""))>0');
  const totals=await evaluate('({records:document.querySelector("#archiveTotal").textContent,rows:document.querySelector("#total").textContent})');
  await evaluate('window.scrollTo(0,0)');
  await capture("field-pocket-history-mobile.png");
  await evaluate('document.querySelector("#archivePanel").scrollIntoView()');await capture("field-archive-records-mobile.png");
  await evaluate('document.querySelectorAll(".archive-row details")[0].open=true');
  assert(await evaluate('document.querySelector(".archive-row details[open] small").textContent.length>0'));
  await evaluate('Array.from(document.querySelectorAll(".event")).find(b=>b.querySelector("strong").textContent==="packet").click()');
  await wait('document.querySelector("#detail").open && document.querySelector("#evidence").textContent.includes("Linked receiver fix")');
  await capture("field-evidence-mobile.png");await click("#detail button");await wait('!document.querySelector("#detail").open');
  await click("#pause");
  assert(await evaluate('document.querySelector("#connection").textContent.includes("Paused")'));
  await click("#pause");await wait('document.querySelector("#connection").textContent==="Connected"');
  await call("Emulation.setDeviceMetricsOverride",{width:1140,height:850,deviceScaleFactor:1,mobile:false});
  await evaluate('window.scrollTo(0,0)');await capture("field-history-desktop.png");
  assert.deepEqual(errors,[]);
  console.log("Mobile and desktop render, time navigation, archive groups, evidence, pause and resume passed.",totals);
} finally {
  if(ws)ws.close();
  const exited=chrome.exitCode===null?once(chrome,"exit"):Promise.resolve();
  chrome.kill("SIGTERM");await exited;
  await fs.rm(profile,{recursive:true,force:true,maxRetries:3,retryDelay:100});
}
