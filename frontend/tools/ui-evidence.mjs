import { chromium } from '@playwright/test';
import { randomBytes, randomUUID } from 'node:crypto';
import { spawn } from 'node:child_process';
import { once } from 'node:events';
import { createServer } from 'node:net';
import { existsSync } from 'node:fs';
import { resolve, join } from 'node:path';
import assert from 'node:assert/strict';
import { startSyntheticTms } from './synthetic-tms.mjs';

const output=process.env.DELLIVERY_UI_EVIDENCE_DIR;
if(!output||!existsSync(output))throw new Error('Set the private evidence directory');
if(process.env.DELLIVERY_DB_NAME!=='dellivery_it'||!process.env.DELLIVERY_DB_PORT||!process.env.DELLIVERY_DB_PASSWORD)
  throw new Error('An owned test PostgreSQL instance is required');
const jar=resolve('target/dellivery-0.1.0-SNAPSHOT.jar');
assert(existsSync(jar),'Build the integrated JAR first');
const fixture=await startSyntheticTms();
const grant=randomUUID();
const tenant=randomUUID();
const listener=createServer();
listener.listen(0,'127.0.0.1');
await once(listener,'listening');
const port=listener.address().port;
await new Promise(resolve=>listener.close(resolve));
const base='http://127.0.0.1:'+port;
const app=spawn(join(process.env.JAVA_HOME,'bin','java.exe'),['-jar',jar,'--server.port='+port],{
  env:{...process.env,DELLIVERY_DB_NAME:'dellivery_ui_it',DELLIVERY_CONTROLLED_ENABLED:'true',
       DELLIVERY_CONTROLLED_TENANT:tenant,DELLIVERY_CONTROLLED_ORIGIN:fixture.origin,
       DELLIVERY_CONTROLLED_TMS_KEY:fixture.key,DELLIVERY_CONTROLLED_COMMAND_GRANT:grant,
       DELLIVERY_CONTROLLED_ADDRESS_KEY:randomBytes(32).toString('base64')},
  stdio:'ignore',windowsHide:true
});
let browser;
const sleep=ms=>new Promise(resolve=>setTimeout(resolve,ms));
async function api(path,body){
  const response=await fetch(base+path,{method:body===undefined?'GET':'POST',
    headers:{'X-Dellivery-Grant':grant,...(body===undefined?{}:{'Content-Type':'application/json'})},
    body:body===undefined?undefined:JSON.stringify(body)});
  if(!response.ok)throw new Error('Local API '+path+' HTTP '+response.status);
  return response.status===204?null:response.json();
}
async function screenshot(page,name){
  const path=join(output,name);
  if(existsSync(path))throw new Error('Evidence screenshot already exists');
  await page.evaluate(()=>window.scrollTo(0,0));
  await page.screenshot({path,fullPage:true});
}
try{
  let ready=false;
  for(let i=0;i<80;i++){
    if(app.exitCode!==null)throw new Error('Packaged app exited before readiness');
    try{const response=await fetch(base+'/actuator/health/readiness');if(response.ok){ready=true;break;}}catch{/* waiting */}
    await sleep(400);
  }
  assert(ready,'App did not become ready');
  const scan=await api('/local/scans',{});
  assert.equal((await api('/local/scans/'+scan.id+'/next',{})).state,'COMPLETE');
  let desk=await api('/local/desk');
  assert.equal(desk.metrics.eligible,7);
  const held=desk.rows.find(row=>row.reason==='FUTURE_DELIVERY_REQUESTED');
  const tamil=desk.rows.find(row=>row.reason==='CUSTOMER_NOT_REACHABLE'&&row.language==='TA');
  assert(held&&tamil);
  const date=new Date(Date.now()+5.5*3600000+86400000);
  if(date.getUTCDay()===0)date.setUTCDate(date.getUTCDate()+1);
  const day=date.toISOString().slice(0,10);
  const turn=(id,text)=>api('/local/cases/'+id+'/turns',{commandId:randomUUID(),text});
  assert.equal((await turn(held.id,day+' evening')).status,'RECAP');
  assert.equal((await turn(held.id,'confirm 1 '+day+' evening')).status,'HELD');
  assert.equal(fixture.posts.get('SYN-2'),1);
  browser=await chromium.launch({channel:'msedge',headless:true});
  const context=await browser.newContext({viewport:{width:1480,height:960},deviceScaleFactor:1});
  const page=await context.newPage();
  const browserErrors=[];
  page.on('pageerror',error=>browserErrors.push(error.message));
  await page.goto(base+'/ui/index.html',{waitUntil:'networkidle'});
  await page.getByLabel('Operator grant').fill('invalid-local-grant');
  await page.getByRole('button',{name:'Connect'}).click();
  await page.getByRole('alert').filter({hasText:'Access denied'}).waitFor();
  await page.getByRole('button',{name:'Sign out'}).click();
  await page.getByLabel('Operator grant').fill(grant);
  await page.getByRole('button',{name:'Connect'}).click();
  await page.getByRole('button',{name:held.id.slice(0,8).toUpperCase()}).waitFor();
  await page.getByRole('button',{name:held.id.slice(0,8).toUpperCase()}).click();
  await page.getByRole('heading',{name:'Case evidence'}).waitFor();
  await page.locator('.evidence-box').getByText('Write unavailable',{exact:true}).waitFor();
  await screenshot(page,'PHASE_3_OPS_HELD.png');
  await page.getByLabel('State').selectOption('HELD');
  await page.waitForFunction(()=>document.querySelectorAll('tbody tr').length===1);
  assert.equal(await page.locator('tbody tr').count(),1);
  await page.getByRole('button',{name:'Clear filters'}).click();
  await page.getByRole('button',{name:tamil.id.slice(0,8).toUpperCase()}).waitFor();
  await page.getByRole('button',{name:tamil.id.slice(0,8).toUpperCase()}).click();
  await page.getByRole('button',{name:'Customer session'}).click();
  await page.getByRole('heading',{name:'Delivery conversation'}).waitFor();
  await page.getByText('விநியோகத்திற்கு ஏற்ற தேதி மற்றும் நேரத்தைத் தேர்ந்தெடுக்கவும்.').waitFor();
  const message=page.getByRole('textbox',{name:'Message'});
  await message.fill(day+' காலை');
  await page.getByRole('button',{name:'Send',exact:true}).click();
  await page.getByText(/உறுதி செய்யவும் 1/).waitFor();
  await message.fill('மாலை');
  await page.getByRole('button',{name:'Send',exact:true}).click();
  await page.getByText(/உறுதி செய்யவும் 2/).waitFor();
  assert.equal(fixture.posts.get('SYN-1')??0,0);
  await page.waitForFunction(()=>Array.from(document.querySelectorAll('button')).some(button=>
    button.textContent==='Confirm current recap'&&!button.disabled));
  await screenshot(page,'PHASE_3_CUSTOMER_TAMIL_RECAP.png');
  await page.getByRole('button',{name:'Confirm current recap'}).click();
  await page.getByText('உறுதி செய்த விநியோக நேரம் பதிவு செய்யப்பட்டது.').waitFor({timeout:25000});
  assert.equal(fixture.posts.get('SYN-1'),1);
  assert.equal(fixture.histories.get('SYN-1')[0].slot,'evening');
  await page.setViewportSize({width:430,height:850});
  await page.locator('.chat-body').evaluate(element=>{element.scrollTop=element.scrollHeight;});
  await screenshot(page,'PHASE_3_CUSTOMER_MOBILE.png');
  await page.setViewportSize({width:1480,height:960});
  await page.getByRole('button',{name:'Close session'}).click();
  await page.getByRole('button',{name:held.id.slice(0,8).toUpperCase()}).click();
  await page.getByRole('button',{name:'Read back'}).click();
  await page.locator('.evidence-box').getByText('Attributable effect',{exact:true}).waitFor({timeout:20000});
  assert.equal(fixture.posts.get('SYN-2'),1);
  await screenshot(page,'PHASE_3_OPS_VERIFIED.png');
  desk=await api('/local/desk');
  assert.equal(desk.metrics.verified,2);
  assert.equal(desk.metrics.bookings,2);
  const takeover=desk.rows.find(row=>row.reason==='COD_NOT_READY'&&row.brand==='STANDARD');
  assert(takeover);
  await page.getByRole('button',{name:takeover.id.slice(0,8).toUpperCase()}).click();
  await page.getByRole('button',{name:'Take ownership'}).click();
  await page.waitForFunction(()=>document.querySelector('.summary-grid')?.textContent?.includes('Human'));
  assert.equal(await page.getByRole('button',{name:'Take ownership'}).isDisabled(),true);
  await page.getByRole('button',{name:'Ask approved question'}).click();
  await page.getByText('Human question accepted synthetic',{exact:true}).waitFor();
  await screenshot(page,'PHASE_3_OPS_TAKEOVER.png');
  assert.equal(browserErrors.length,0,'Browser JavaScript error');
  assert(!(await page.content()).includes(grant));
  assert(!(await page.content()).includes(fixture.key));
  console.log('UI E2E PASS: real packaged React, seven imported cases, held inspection/filter, scoped Tamil chat correction, one effect, read-back without replay, two verified booking proxies, desktop and mobile screenshots.');
  await context.close();
}finally{
  if(browser)await browser.close();
  if(app.exitCode===null){app.kill();await once(app,'exit');}
  await fixture.close();
}
