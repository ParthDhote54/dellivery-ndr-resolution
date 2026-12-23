import { startSyntheticTms } from './synthetic-tms.mjs';
import { randomUUID, randomBytes } from 'node:crypto';
import { spawn } from 'node:child_process';
import { once } from 'node:events';
import { join, resolve } from 'node:path';
import { existsSync } from 'node:fs';

const grant=process.env.DELLIVERY_CONTROLLED_COMMAND_GRANT;
if(!grant||!/^[A-Za-z0-9_-]{24,128}$/.test(grant))throw new Error('Provide a fresh local synthetic operator grant in the environment');
if(process.env.DELLIVERY_DB_NAME!=='dellivery_local'||!process.env.DELLIVERY_DB_PASSWORD||!process.env.DELLIVERY_DB_PORT)
  throw new Error('Prepare the dedicated dellivery_local database first');
const jar=resolve('target/dellivery-0.1.0-SNAPSHOT.jar');
if(!existsSync(jar))throw new Error('Build the React assets and packaged JAR first');
const port=Number(process.env.SERVER_PORT??8080);
if(!Number.isInteger(port)||port<1024||port>65535)throw new Error('Choose a valid free localhost HTTP port');
const fixture=await startSyntheticTms();
const app=spawn(join(process.env.JAVA_HOME,'bin','java.exe'),['-jar',jar,'--server.port='+port],{
  env:{...process.env,DELLIVERY_CONTROLLED_ENABLED:'true',DELLIVERY_CONTROLLED_TENANT:randomUUID(),
    DELLIVERY_CONTROLLED_ORIGIN:fixture.origin,DELLIVERY_CONTROLLED_TMS_KEY:fixture.key,
    DELLIVERY_CONTROLLED_ADDRESS_KEY:randomBytes(32).toString('base64'),
    DELLIVERY_CONTROLLED_EVALUATOR_ENABLED:'false'},stdio:'inherit',windowsHide:true
});
let closing=false;
async function close(){
  if(closing)return;closing=true;
  if(app.exitCode===null){app.kill();await once(app,'exit');}
  await fixture.close();
}
process.once('SIGINT',()=>void close());
process.once('SIGTERM',()=>void close());
console.log('Synthetic desk: http://127.0.0.1:'+port+'/ui/index.html. Use your local operator grant, then Sync NDR feed. Ctrl+C ends the run.');
await once(app,'exit');
await close();
