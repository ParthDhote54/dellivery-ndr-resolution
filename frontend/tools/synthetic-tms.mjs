import { createServer } from 'node:http';
import { createHash, randomUUID } from 'node:crypto';

const digest = value => createHash('sha256').update(value).digest('hex');
export async function startSyntheticTms() {
  const key = randomUUID();
  const reasonRows = [
    ['CUSTOMER_NOT_REACHABLE','STANDARD','TA'],
    ['FUTURE_DELIVERY_REQUESTED','STANDARD','EN'],
    ['ADDRESS_ISSUE','STANDARD','HI'],
    ['COD_NOT_READY','STANDARD','HINGLISH'],
    ['CUSTOMER_REFUSED','RESTRICTED','EN'],
    ['CUSTOMER_NOT_REACHABLE','RESTRICTED','HI'],
    ['COD_NOT_READY','RESTRICTED','EN']
  ];
  const records = reasonRows.map(([reason,brand,language],index)=>({
    id:randomUUID(),awb:'SYN-'+(index+1),contact:randomUUID(),attempt:1,
    reason,brand,language,observedAt:new Date(Date.now()-(index+1)*60000).toISOString()
  }));
  const histories = new Map(records.map(r=>[r.awb,[]]));
  const accepted = new Map();
  const blocked = new Set(['SYN-2']);
  const posts = new Map();
  const send = (res,code,body) => {
    const text = body === undefined ? '' : JSON.stringify(body);
    res.writeHead(code,{'Content-Type':'application/json','Content-Length':Buffer.byteLength(text)});
    res.end(text);
  };
  const server=createServer(async (req,res)=>{
    if(req.headers.authorization!=='Bearer '+key){send(res,401);return;}
    const url=new URL(req.url,'http://127.0.0.1');
    if(req.method==='GET'&&url.pathname==='/v1/ndr'){
      const selected=url.searchParams.get('awb');
      const source=selected?records.filter(r=>r.awb===selected):records;
      const page=Number(url.searchParams.get('page'));
      const start=(page-1)*50;
      send(res,200,{data:source.slice(start,start+50),total:source.length,next_page:start+50<source.length?page+1:null});return;
    }
    if(req.method==='GET'&&url.pathname.startsWith('/v1/pincodes/')){
      const pincode=url.pathname.split('/').at(-1);
      send(res,200,{pincode,serviceable:pincode==='111111'});return;
    }
    const match=/^\/v1\/shipments\/(SYN-\d+)(?:\/([a-z-]+))?$/.exec(url.pathname);
    if(!match||!histories.has(match[1])){send(res,404);return;}
    const [,awb,action]=match;
    const history=histories.get(awb);
    if(req.method==='GET'&&!action){
      const booking=history.findLast(e=>e.kind==='REATTEMPT');
      const address=history.findLast(e=>e.kind==='ADDRESS');
      send(res,200,{awb,status:'OPEN',attempt:1,bookedDate:booking?.date??null,bookedSlot:booking?.slot??null,
        history,paymentMode:history.some(e=>e.kind==='PREPAID')?'PREPAID':'COD',
        returned:history.some(e=>e.kind==='RTO'),optedOut:history.some(e=>e.kind==='OPT_OUT'),
        addressDigest:address?.bodyDigest??digest('synthetic prior address')});return;
    }
    const kinds={'reattempt':'REATTEMPT','address':'ADDRESS','payment-mode':'PREPAID','rto':'RTO','opt-out':'OPT_OUT'};
    if(req.method!=='POST'||!action||!kinds[action]){send(res,404);return;}
    const token=req.headers['idempotency-key'];
    if(typeof token!=='string'){send(res,400);return;}
    let raw='';
    for await(const chunk of req){raw+=chunk;if(raw.length>1024){send(res,413);return;}}
    let body;
    try{body=JSON.parse(raw);}catch{send(res,400);return;}
    posts.set(awb,(posts.get(awb)??0)+1);
    const signature=awb+'|'+action+'|'+raw;
    if(accepted.has(token)&&accepted.get(token)!==signature){send(res,409);return;}
    if(!accepted.has(token)){
      accepted.set(token,signature);
      history.push({id:randomUUID(),request:token,attempt:1,kind:kinds[action],
        date:action==='reattempt'?body.date:null,slot:action==='reattempt'?body.slot:null,
        bodyDigest:action==='reattempt'?null:digest(raw)});
    }
    if(blocked.delete(awb)){res.destroy();return;}
    send(res,204);
  });
  await new Promise((resolve,reject)=>{server.once('error',reject);server.listen(0,'127.0.0.1',resolve);});
  return {key,origin:'http://127.0.0.1:'+server.address().port,records,posts,histories,
    async close(){await new Promise(resolve=>server.close(resolve));}};
}
