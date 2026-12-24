import { useCallback, useEffect, useRef, useState } from 'react';
import { createRoot } from 'react-dom/client';
import type { FormEvent } from 'react';
import { call, detectServerMode, exchangeDemoSession, revokeHostedSession } from './api';
import type { CaseView, Desk, Scan, Customer, Reply } from './api';
import './style.css';

const label = (value: string) => value.toLowerCase().replaceAll('_', ' ').replace(/^./, c => c.toUpperCase());
const handle = (id: string) => id.slice(0, 8).toUpperCase();
const date = (value: string | null) => value ? new Date(value).toLocaleString('en-IN', { dateStyle: 'medium', timeStyle: 'short', timeZone: 'Asia/Kolkata' }) : 'Unavailable';

function App({hostedDemo}:{hostedDemo:boolean}) {
  const [grant, setGrant] = useState('');
  const [draftGrant, setDraftGrant] = useState('');
  const [desk, setDesk] = useState<Desk | null>(null);
  const [selected, setSelected] = useState<string | null>(null);
  const [detail, setDetail] = useState<CaseView | null>(null);
  const [error, setError] = useState('');
  const [loading, setLoading] = useState(false);
  const [search, setSearch] = useState('');
  const [reason, setReason] = useState('');
  const [state, setState] = useState('');
  const [brand, setBrand] = useState('');
  const [owner, setOwner] = useState('');
  const [language, setLanguage] = useState('');
  const [offset, setOffset] = useState(0);
  const [scan, setScan] = useState<Scan | null>(null);
  const [scanning, setScanning] = useState(false);
  const [customerToken, setCustomerToken] = useState('');
  const [mode, setMode] = useState<'desk'|'customer'>('desk');

  const load = useCallback(async () => {
    if (!grant) return;
    setLoading(true);
    try {
      const query = new URLSearchParams({ search, reason, state, brand, owner, language, offset: String(offset) });
      const data = await call<Desk>('/local/desk?' + query, grant);
      setDesk(data); setError('');
    } catch (e) { setError((e as Error).message); }
    finally { setLoading(false); }
  }, [grant, search, reason, state, brand, owner, language, offset]);

  const inspect = useCallback(async (id: string) => {
    if (!grant) return;
    setSelected(id); setDetail(null);
    try { setDetail(await call<CaseView>('/local/cases/' + id, grant)); setError(''); }
    catch (e) { setError((e as Error).message); }
  }, [grant]);

  useEffect(() => { void load(); }, [load]);
  useEffect(() => {
    if (!grant || mode !== 'desk') return;
    const timer = setInterval(() => { void load(); }, 15000);
    return () => clearInterval(timer);
  }, [grant, load, mode]);

  async function submitGrant(e: FormEvent) {
    e.preventDefault();
    const entered = draftGrant.trim();
    if (!entered) return;
    setError('');
    if (mode === 'customer') { setCustomerToken(entered); setDraftGrant(''); return; }
    setLoading(true);
    try {
      let sessionToken = entered;
      if (hostedDemo && !/^[A-Za-z0-9_-]{43}$/.test(entered)) {
        sessionToken = await exchangeDemoSession(entered);
      }
      const query = new URLSearchParams({ search, reason, state, brand, owner, language, offset: String(offset) });
      const data = await call<Desk>('/local/desk?' + query, sessionToken);
      setDesk(data); setGrant(sessionToken); setDraftGrant(''); setError('');
    } catch (err) {
      setError((err as Error).message);
    } finally {
      setLoading(false);
    }
  }
  async function runScan() {
    setScanning(true); setError('');
    try {
      let current = await call<Scan>('/local/scans', grant, {});
      setScan(current);
      for (let i = 0; current.state === 'RUNNING' && i < 200; i++) {
        current = await call<Scan>('/local/scans/' + current.id + '/next', grant, {});
        setScan(current);
      }
      await load();
    } catch(e) { setError((e as Error).message); } finally { setScanning(false); }
  }
  async function act(path: string, body: unknown = {}) {
    if (!selected) return;
    setLoading(true);
    try {
      await call('/local/cases/' + selected + path, grant, body);
      await inspect(selected); await load();
    } catch (e) {setError((e as Error).message);}
    finally {setLoading(false);}
  }
  async function createCustomerSession() {
    if(!selected) return;
    try {
      const result = await call<{token:string}>('/local/cases/'+selected+'/customer-session', grant, {});
      setCustomerToken(result.token); setMode('customer');
    } catch (e) {setError((e as Error).message);}
  }
  function clearFilters() {setSearch('');setReason('');setState('');setBrand('');setOwner('');setLanguage('');setOffset(0);}
  function filter(setter: (value: string) => void, value: string) {setter(value);setOffset(0);}

  return <div className="app">
    <aside className="sidebar">
      <div className="brandmark"><span className="mark">D</span><div>Dellivery<span>EXCEPTION DESK</span></div></div>
      <div className="side-group"><div className="side-label">WORKSPACE</div>
        <button className={mode==='desk'?'nav active':'nav'} onClick={()=>setMode('desk')}><span>▦</span>Operations</button>
        <button className={mode==='customer'?'nav active':'nav'} onClick={()=>setMode('customer')}><span>◉</span>Customer chat</button>
      </div>
      <div className="side-bottom"><span className="dot"/> {hostedDemo?'Hosted synthetic demonstration':'Controlled test environment'} <div>No real outreach enabled</div></div>
    </aside>
    <main className="workspace">
      <header className="topbar"><div className="crumb">Last mile <span>/</span> {mode==='desk'?'Operations':'Customer'}</div><div className="top-actions"><span className="tag">SYNTHETIC DATA</span>{grant&&<button className="text-button" onClick={()=>{void revokeHostedSession(grant);setGrant('');setDesk(null);setDetail(null);setSelected(null);setCustomerToken('');setError('');}}>Sign out</button>}</div></header>
      {mode==='customer' && customerToken ? <CustomerChat token={customerToken} hostedDemo={hostedDemo} onExit={()=>{setCustomerToken('');setMode('desk');}} /> :
      !(mode==='desk'?grant:customerToken) ? <div className="signin"><span className="overline">{hostedDemo?'DELLIVERY SYNTHETIC DEMO':'DELLIVERY LOCAL'}</span><h1>{mode==='desk'?'Connect to your desk':'Start a private conversation'}</h1><p>{mode==='desk' ? (hostedDemo ? 'Enter the authorized demo access code or a scoped 43-character operator token. Synthetic data only.' : 'Enter the scoped synthetic operator grant supplied by your local test session. Use invented data only.') : 'Enter the scoped synthetic participant token supplied by your '+(hostedDemo?'authorized demo administrator':'local test session')+'. Use invented data only.'}</p>{error && <div className="alert" role="alert">{error}</div>}<form onSubmit={e=>void submitGrant(e)}><label>{mode==='desk'?(hostedDemo?'Demo access code or operator token':'Operator grant'):'Participant token'}<input autoFocus type="password" value={draftGrant} onChange={e=>setDraftGrant(e.target.value)} required /></label><button className="primary" disabled={loading}>{loading?'Connecting…':'Connect'}</button></form></div> :
      <>
        <section className="heading"><div><div className="overline">LAST-MILE CONTROL</div><h1>Exceptions &amp; recovery</h1><p>Prioritize uncertain instructions, suppression and overdue work.</p></div><div className="actions"><button className="secondary" onClick={()=>void load()} disabled={loading}>Refresh</button><button className="primary" onClick={()=>void runScan()} disabled={scanning}>{scanning?'Scanning…':'Sync NDR feed'}</button></div></section>
        {error && <div className="alert" role="alert">{error}{desk?' · Previous data may be stale.':''}</div>}
        <div className="feed"><span className={'feed-indicator '+(desk?.scanState==='COMPLETE'?'good':'warn')}/><strong>Feed {desk?.scanState ? label(desk.scanState) : 'unavailable'}</strong><span>Last update {date(desk?.scanUpdatedAt ?? null)} IST</span>{scan&&<span> · {scan.seen} scanned / {label(scan.state)}</span>}</div>
        <div className="metrics">{[
          ['Eligible failures',desk?.metrics.eligible,'All matching failures'],
          ['Verified dispositions',desk?.metrics.verified,'Independent effect evidence'],
          ['Held / uncertain',desk?.metrics.held,'Needs reconciliation'],
          ['Open workload',desk?.metrics.unresolved,'Unresolved cases']
        ].map(([title,value,description])=><article className="metric" key={String(title)}><span>{title}</span><strong>{value??'—'}</strong><small>{description}</small></article>)}</div>
        <div className="stats-strip"><span>Accepted synthetic openings <b>{desk?.metrics.opened??'—'}</b></span><span>Within 30 min <b>{desk?desk.metrics.onTimeOpenings+'/'+desk.metrics.eligible:'—'}</b></span><span>Replies <b>{desk?.metrics.replied??'—'}</b></span><span>Booking proxy <b>{desk?desk.metrics.bookings+'/'+desk.metrics.eligibleShipments:'—'}</b></span><span>Median resolution <b>{desk?.metrics.medianMinutes==null?'Unavailable':Math.round(desk.metrics.medianMinutes)+' min'}</b></span><span>Receipts <b>Unavailable</b></span></div>
        <section className="workarea">
          <div className="queue panel"><div className="panel-head"><div><h2>Exception queue</h2><p>Sorted by risk and current work.</p></div><span className="count">{desk?.rows.length??0} shown</span></div>
            <div className="filters"><label>Case reference<input placeholder="Search handle" value={search} onChange={e=>filter(setSearch,e.target.value)}/></label>
            <label>Reason<select value={reason} onChange={e=>filter(setReason,e.target.value)}><option value="">All reasons</option>{['CUSTOMER_NOT_REACHABLE','ADDRESS_ISSUE','FUTURE_DELIVERY_REQUESTED','CUSTOMER_REFUSED','COD_NOT_READY'].map(v=><option key={v} value={v}>{label(v)}</option>)}</select></label>
            <label>State<select value={state} onChange={e=>filter(setState,e.target.value)}><option value="">All states</option>{['OPEN','HELD','SENDING','VERIFIED','SUPPRESSED','SUPPRESSION_DEBT','OVERDUE','INCIDENT','HUMAN_OWNER','REJECTED','CANCELLED'].map(v=><option key={v} value={v}>{label(v)}</option>)}</select></label>
            <label>Brand<select value={brand} onChange={e=>filter(setBrand,e.target.value)}><option value="">All brands</option><option>STANDARD</option><option>RESTRICTED</option></select></label>
            <label>Owner<select value={owner} onChange={e=>filter(setOwner,e.target.value)}><option value="">All owners</option><option>AUTOMATION</option><option>HUMAN</option></select></label>
            <label>Language<select value={language} onChange={e=>filter(setLanguage,e.target.value)}><option value="">All languages</option>{['EN','HI','HINGLISH','TA'].map(v=><option key={v}>{v}</option>)}</select></label>
            <button className="text-button" onClick={clearFilters}>Clear filters</button></div>
            <div className="table-scroll"><table><thead><tr><th>Case / brand</th><th>Reason</th><th>Status</th><th>Owner</th></tr></thead><tbody>{desk?.rows.map(row=><tr key={row.id} className={selected===row.id?'selected':''}><td><button className="case-link" onClick={()=>void inspect(row.id)}>{handle(row.id)}</button><small>{label(row.brand)}</small></td><td>{label(row.reason)}</td><td><span className={'status '+row.status.toLowerCase()}>{label(row.status)}</span></td><td>{label(row.owner)}<small>{row.language}</small></td></tr>)}</tbody></table>
            {!desk?.rows.length&&<div className="empty">{loading?'Loading case queue…':desk?'No matching cases.':'Case data unavailable.'}</div>}</div>
            <div className="pagination"><button className="secondary" disabled={offset===0} onClick={()=>setOffset(Math.max(0,offset-50))}>Previous</button><span>Page {Math.floor(offset/50)+1}</span><button className="secondary" disabled={desk?.nextOffset==null} onClick={()=>setOffset(desk?.nextOffset??offset)}>Next</button></div>
          </div>
          <div className="detail panel">{detail&&selected?<><div className="panel-head"><div><div className="overline">CASE {handle(selected)}</div><h2>Case evidence</h2></div><span className={'status '+(detail.actionState??'open').toLowerCase()}>{label(detail.actionState??detail.reply?.status??'open')}</span></div>
            <div className="detail-body"><div className="summary-grid"><div><span>Contact</span><strong>{label(detail.contactState)}</strong></div><div><span>Owner</span><strong>{label(detail.owner)}</strong></div><div><span>Latest revision</span><strong>{detail.revision??detail.reply?.revision??0}</strong></div><div><span>Language / brand</span><strong>{detail.language} · {detail.brand}</strong></div><div><span>Opt-out sync</span><strong>{label(detail.optOutSync)}</strong></div><div><span>Quota</span><strong>{label(detail.quotaState)}</strong></div><div><span>Failure observed</span><strong>{date(detail.failureAt)}</strong></div><div><span>Next silence deadline</span><strong>{date(detail.nextDue)}</strong></div></div>
            <div className="evidence-box"><h3>Action and verification</h3><div>{detail.actionKind?label(detail.actionKind):'No action reserved'}</div><p>{detail.reason?label(detail.reason):'Awaiting valid current authority'}</p><p>Attributed effects: <b>{detail.effectCount??'Unavailable'}</b></p><p>Verified at: {date(detail.verifiedAt)}</p></div>
            <div className="detail-actions"><button className="primary" disabled={loading||detail.owner==='HUMAN'} onClick={()=>void act('/claim',{expectedEpoch:detail.ownerEpoch})}>Take ownership</button><button className="secondary" disabled={loading||!['HELD','SENDING'].includes(detail.actionState??'')} onClick={()=>void act('/reconcile')}>Read back</button><button className="secondary" disabled={loading||detail.contactState==='SUPPRESSED'} onClick={()=>void createCustomerSession()}>Customer session</button>{detail.owner==='HUMAN'&&<button className="secondary" disabled={loading||detail.contactState!=='IN_SCOPE'||['PENDING','SENDING','HELD','INCIDENT','VERIFIED'].includes(detail.actionState??'')} onClick={()=>void act('/question',{commandId:crypto.randomUUID(),expectedEpoch:detail.ownerEpoch,expectedRevision:detail.revision})}>Ask approved question</button>}{detail.contactState==='SUPPRESSED'&&<button className="secondary" disabled={loading||detail.optOutSync==='VERIFIED'} onClick={()=>void act('/sync-opt-out')}>Check opt-out sync</button>}</div>
            <div className="revision-list"><h3>Choice and consent history</h3>{detail.revisions?.length?detail.revisions.map(revision=><div key={revision.revision} className="revision-row"><b>Rev {revision.revision} · {label(revision.kind)}{revision.date?' · '+revision.date+' '+label(revision.slot??''):''}</b><small>{revision.state?label(revision.state):'Proposal only'} · Consent {revision.consentAt?date(revision.consentAt):'not recorded'} · Policy v{revision.policyVersion}</small></div>):<p>No choice recorded.</p>}</div>
            <div className="timeline"><h3>Masked timeline</h3>{detail.timeline.map(event=><div key={event.sequence} className="timeline-row"><i/><div><strong>{label(event.event)}</strong><small>Revision {event.revision} · {date(event.at)}</small></div></div>)}</div></div></>:<div className="empty detail-empty"><div className="empty-icon">▤</div><h2>Select a case</h2><p>Inspect its consent, ownership, recovery status and timeline.</p></div>}</div>
        </section>
        <footer>{hostedDemo?'Hosted synthetic environment':'Controlled local environment'} · Physical delivery and prevented returns unavailable · {desk?.metrics.overdue??'—'} overdue · {desk?.metrics.human??'—'} assigned
          {desk?.usage&&<div>Cost per booking proxy: {desk.usage.costInr==null?'Unavailable':desk.usage.costInr} · {desk.usage.acceptedSyntheticMessages} accepted synthetic messages · {desk.usage.tenantTmsReservations} tenant-wide TMS reservations · {desk.usage.providerCalls} provider calls</div>}</footer>
      </>}
    </main>
  </div>;
}

function CustomerChat({token,hostedDemo,onExit}:{token:string;hostedDemo:boolean;onExit:()=>void}) {
  const [chat,setChat] = useState<Customer|null>(null);
  const [messages,setMessages] = useState<{text:string;actor:'customer'|'desk'}[]>([]);
  const [input,setInput]=useState('');
  const [busy,setBusy]=useState(false);
  const [error,setError]=useState('');
  const chatBody=useRef<HTMLDivElement>(null);
  const latestHumanMessage=useRef<number|null>(null);
  useEffect(()=>{
    let active=true;
    const refresh=async (initial:boolean)=>{
      try{
        const data=await call<Customer>('/customer/case',token,undefined,'customer');
        if(!active)return;
        setChat(data);
        if(data.opening && (initial || data.messageSequence!==null&&data.messageSequence!==latestHumanMessage.current)){
          const text=data.opening;
          setMessages(old=>initial?[{text,actor:'desk'}]:[...old,{text,actor:'desk'}]);
          latestHumanMessage.current=data.messageSequence;
        }
      }catch(e){if(active)setError((e as Error).message);}
    };
    void refresh(true);
    const timer=setInterval(()=>{void refresh(false);},10000);
    return()=>{active=false;clearInterval(timer);};
  },[token]);
  useEffect(()=>{chatBody.current?.scrollTo({top:chatBody.current.scrollHeight,behavior:'instant'});},[messages]);
  async function send(text:string) {
    if(!text.trim()) return;
    setBusy(true);setError('');setInput('');
    // Avoid duplicating protected address payload in the browser transcript.
    const displayed=text.startsWith('address ')?'Protected address supplied':text;
    setMessages(old=>[...old,{text:displayed,actor:'customer'}]);
    try {
      const reply=await call<Reply|null>('/customer/turns',token,{commandId:crypto.randomUUID(),text},'customer');
      if(reply?.message)setMessages(old=>[...old,{text:reply.message??'',actor:'desk'}]);
      setChat(await call<Customer>('/customer/case',token,undefined,'customer'));
    } catch(e){setError((e as Error).message);} finally{setBusy(false);}
  }
  async function close() {
    setBusy(true);
    try { await call('/customer/revoke',token,{},'customer'); onExit(); }
    catch(e) {setError((e as Error).message);setBusy(false);}
  }
  return <section className="chat-wrap"><div className="heading"><div><div className="overline">PROTECTED SYNTHETIC SESSION</div><h1>Delivery conversation</h1><p>Confirm a feasible instruction or choose a safe alternative.</p></div><button className="secondary" disabled={busy} onClick={()=>void close()}>Close session</button></div>
    <div className="chat panel"><div className="chat-head"><span className="mark">D</span><div><b>Dellivery support</b><small>{hostedDemo?'Hosted synthetic participant':'Local synthetic participant'}</small></div><span className="tag">{chat?.language??'LANGUAGE'}</span></div>
    <div className="chat-body" ref={chatBody} aria-live="polite">{messages.map((msg,i)=><div key={i} className={'bubble '+msg.actor}>{msg.text}</div>)}{error&&<div className="alert">{error}</div>}</div>
    {chat?.reply&&<div className="chat-state" role="status">{label(chat.reply.status)}</div>}
    <div className="quick"><button onClick={()=>void send('language en')} disabled={busy}>English</button><button onClick={()=>void send('language hi')} disabled={busy}>हिन्दी</button><button onClick={()=>void send('language hinglish')} disabled={busy}>Hinglish</button><button onClick={()=>void send('language ta')} disabled={busy}>தமிழ்</button></div>
    {chat?.confirmation&&<button className="confirm-chat" disabled={busy} onClick={()=>void send(chat.confirmation??'')}>Confirm current recap</button>}
    <form className="chat-compose" onSubmit={e=>{e.preventDefault();void send(input);}}><input aria-label="Message" value={input} onChange={e=>setInput(e.target.value)} placeholder="Your message" disabled={busy||chat?.reply===null}/><button className="primary" disabled={busy||!input.trim()||chat?.reply===null}>Send</button></form></div></section>;
}
void detectServerMode().then(hostedDemo=>createRoot(document.getElementById('root')!).render(<App hostedDemo={hostedDemo}/>));
