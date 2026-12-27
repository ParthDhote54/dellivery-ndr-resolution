import { useCallback, useEffect, useRef, useState } from 'react';
import { createRoot } from 'react-dom/client';
import type { FormEvent } from 'react';
import { ApiError, call, detectServerMode, exchangeDemoSession, isLlmActive, revokeHostedSession } from './api';
import type { CaseView, Desk, Scan, Customer, Reply } from './api';
import { BrandMark, formatLabel, MetricCard, SkeletonRows, StatusBadge } from './components';
import {
  IconActivity,
  IconAlertTriangle,
  IconArrowRight,
  IconCheckCircle,
  IconChevronLeft,
  IconChevronRight,
  IconClock,
  IconFile,
  IconGlobe,
  IconGrid,
  IconLayers,
  IconLock,
  IconLogOut,
  IconMessage,
  IconRefresh,
  IconSend,
  IconShield,
  IconUser,
} from './icons';
import './style.css';

const handle = (id: string) => id.slice(0, 8).toUpperCase();
const formatDate = (value: string | null) =>
  value
    ? new Date(value).toLocaleString('en-IN', {
        dateStyle: 'medium',
        timeStyle: 'short',
        timeZone: 'Asia/Kolkata',
      })
    : 'Unavailable';

function evidenceTone(state: string | null | undefined) {
  if (!state) return '';
  const k = state.toLowerCase();
  if (k === 'verified') return 'verified';
  if (k === 'suppressed' || k === 'cancelled') return 'suppressed';
  if (['held', 'sending', 'incident', 'rejected'].includes(k)) return 'held';
  return '';
}

function App({ hostedDemo }: { hostedDemo: boolean }) {
  const [grant, setGrant] = useState('');
  const [deskReadOnly, setDeskReadOnly] = useState(false);
  const [draftGrant, setDraftGrant] = useState('');
  const [desk, setDesk] = useState<Desk | null>(null);
  const [selected, setSelected] = useState<string | null>(null);
  const [detail, setDetail] = useState<CaseView | null>(null);
  const [error, setError] = useState('');
  const [queueError, setQueueError] = useState('');
  const [queueRefreshedAt, setQueueRefreshedAt] = useState<string | null>(null);
  const queueRequest = useRef(0);
  const [loading, setLoading] = useState(false);
  const [detailLoading, setDetailLoading] = useState(false);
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
  const [mode, setMode] = useState<'desk' | 'customer'>('desk');

  const load = useCallback(async () => {
    if (!grant) return;
    const request = ++queueRequest.current;
    setLoading(true);
    try {
      const query = new URLSearchParams({ search, reason, state, brand, owner, language, offset: String(offset) });
      const data = await call<Desk>('/local/desk?' + query, grant);
      if (request !== queueRequest.current) return;
      setDesk(data);
      setQueueRefreshedAt(new Date().toISOString());
      setQueueError('');
    } catch (e) {
      if (request === queueRequest.current) setQueueError((e as Error).message);
    } finally {
      if (request === queueRequest.current) setLoading(false);
    }
  }, [grant, search, reason, state, brand, owner, language, offset]);

  const inspect = useCallback(async (id: string) => {
    if (!grant) return;
    setSelected(id);
    setDetail(null);
    setDetailLoading(true);
    try {
      setDetail(await call<CaseView>('/local/cases/' + id, grant));
      setError('');
    } catch (e) {
      setError((e as Error).message);
    } finally {
      setDetailLoading(false);
    }
  }, [grant]);

  useEffect(() => {
    if (!grant || mode !== 'desk') return;
    void load();
    const timer = setInterval(() => { void load(); }, 15000);
    return () => {
      clearInterval(timer);
      queueRequest.current += 1;
    };
  }, [grant, load, mode]);

  async function submitGrant(e: FormEvent) {
    e.preventDefault();
    const entered = draftGrant.trim();
    if (!entered || loading) return;
    setError('');
    const needsExchange = hostedDemo && !/^[A-Za-z0-9_-]{43}$/.test(entered);
    if (mode === 'customer') {
      setLoading(true);
      try {
        const token = needsExchange ? (await exchangeDemoSession(entered, 'CUSTOMER')).token : entered;
        await call<Customer>('/customer/case', token, undefined, 'customer');
        setCustomerToken(token);
        setDraftGrant('');
        setError('');
      } catch (err) {
        setError((err as Error).message);
      } finally {
        setLoading(false);
      }
      return;
    }
    setLoading(true);
    try {
      let sessionToken = entered;
      let readOnly = false;
      if (needsExchange) {
        const session = await exchangeDemoSession(entered, 'OPERATIONS');
        sessionToken = session.token;
        readOnly = session.role === 'OPS_VIEW';
      }
      const query = new URLSearchParams({ search, reason, state, brand, owner, language, offset: String(offset) });
      const data = await call<Desk>('/local/desk?' + query, sessionToken);
      setDesk(data);
      setQueueRefreshedAt(new Date().toISOString());
      setQueueError('');
      setDeskReadOnly(readOnly);
      setGrant(sessionToken);
      setDraftGrant('');
      setError('');
    } catch (err) {
      setError((err as Error).message);
    } finally {
      setLoading(false);
    }
  }

  async function runScan() {
    setScanning(true);
    setError('');
    try {
      let current = await call<Scan>('/local/scans', grant, {});
      setScan(current);
      for (let i = 0; current.state === 'RUNNING' && i < 200; i++) {
        current = await call<Scan>('/local/scans/' + current.id + '/next', grant, {});
        setScan(current);
      }
      await load();
    } catch (e) {
      setError((e as Error).message);
    } finally {
      setScanning(false);
    }
  }

  async function act(path: string, body: unknown = {}) {
    if (!selected) return;
    setLoading(true);
    try {
      await call('/local/cases/' + selected + path, grant, body);
      await inspect(selected);
      await load();
    } catch (e) {
      setError((e as Error).message);
    } finally {
      setLoading(false);
    }
  }

  async function createCustomerSession() {
    if (!selected) return;
    try {
      const result = await call<{ token: string }>('/local/cases/' + selected + '/customer-session', grant, {});
      setCustomerToken(result.token);
      setMode('customer');
    } catch (e) {
      setError((e as Error).message);
    }
  }

  function signOut() {
    queueRequest.current += 1;
    setLoading(false);
    setQueueRefreshedAt(null);
    setQueueError('');
    void revokeHostedSession(grant);
    setGrant('');
    setDeskReadOnly(false);
    setDesk(null);
    setDetail(null);
    setSelected(null);
    setCustomerToken('');
    setError('');
    setMode('desk');
  }

  function clearFilters() {
    setSearch(''); setReason(''); setState(''); setBrand(''); setOwner(''); setLanguage(''); setOffset(0);
  }
  function filter(setter: (value: string) => void, value: string) {
    setter(value); setOffset(0);
  }

  const isAuthenticated = mode === 'desk' ? Boolean(grant) : Boolean(customerToken);

  /* ---- Premium Split-Panel Authentication View ---- */
  if (!isAuthenticated) {
    return (
      <div className="auth-shell">
        <aside className="auth-brand" aria-label="Dellivery platform overview">
          <div className="auth-brand-top">
            <BrandMark light subtitle="NDR Resolution" />
            <span className="auth-env-pill">
              <span className="live-dot" aria-hidden="true" />
              {hostedDemo ? 'Hosted synthetic' : 'Local controlled'}
            </span>
          </div>

          <div className="auth-pitch">
            <span className="eyebrow">Last-mile exception platform</span>
            <h1>
              Recover failed deliveries.
              <span>Without unsafe automation.</span>
            </h1>
            <p>
              Deterministic policy enforcement, revision-bound customer consent,
              instant STOP suppression, and independently verified shipment effects
              across English, Hindi, Hinglish, and Tamil.
            </p>

            <div className="pipeline-card">
              <div className="pipeline-label">
                <span>Deterministic control path</span>
                <span>Zero blind replays</span>
              </div>
              <div className="pipeline-steps">
                {[
                  ['01', 'Intake'],
                  ['02', 'Policy'],
                  ['03', 'Consent'],
                  ['04', 'Fence'],
                  ['05', 'Verified'],
                ].map(([num, name], idx) => (
                  <div key={num} className={idx === 4 ? 'pipe-step active' : 'pipe-step'}>
                    <span className="pipe-num">{num}</span>
                    <span className="pipe-name">{name}</span>
                  </div>
                ))}
              </div>
            </div>
          </div>

          <div className="auth-principles">
            <div className="auth-principle">
              <strong>Explicit consent</strong>
              <span>Corrections invalidate prior approvals automatically.</span>
            </div>
            <div className="auth-principle">
              <strong>Contact suppression</strong>
              <span>STOP immediately halts automation across cases.</span>
            </div>
            <div className="auth-principle">
              <strong>Effect verification</strong>
              <span>Every write requires attributable history read-back.</span>
            </div>
          </div>
        </aside>

        <main className="auth-main">
          <div className="auth-card">
            <div className="auth-mobile-brand">
              <BrandMark subtitle="NDR Resolution" />
            </div>
            <div className="auth-switcher" role="tablist" aria-label="Access role">
              <button
                type="button"
                role="tab"
                disabled={loading}
                aria-selected={mode === 'desk'}
                className={mode === 'desk' ? 'auth-tab active' : 'auth-tab'}
                onClick={() => { setMode('desk'); setError(''); setDraftGrant(''); }}
              >
                <IconGrid size={14} /> Operations
              </button>
              <button
                type="button"
                role="tab"
                disabled={loading}
                aria-selected={mode === 'customer'}
                className={mode === 'customer' ? 'auth-tab active' : 'auth-tab'}
                onClick={() => { setMode('customer'); setError(''); setDraftGrant(''); }}
              >
                <IconMessage size={14} /> Customer chat
              </button>
            </div>

            <span className="eyebrow">{hostedDemo ? 'DELLIVERY SYNTHETIC DEMO' : 'DELLIVERY LOCAL'}</span>
            <h2>{mode === 'desk' ? 'Connect to your desk' : 'Start a private conversation'}</h2>
            <p className="auth-desc">
              {mode === 'desk'
                ? hostedDemo
                  ? 'Enter the authorized demo access code or a scoped 43-character operator token. Synthetic data only.'
                  : 'Enter the scoped synthetic operator grant supplied by your local test session. Use invented data only.'
                : hostedDemo
                  ? 'Enter the competition demo code to open a fresh 30-minute synthetic chat, or enter a participant token.'
                  : 'Enter the scoped 30-minute synthetic participant token issued from the operator desk.'}
            </p>

            {error && (
              <div className="alert danger" role="alert">
                <IconAlertTriangle size={15} />
                <span>{error}</span>
              </div>
            )}

            <form className="auth-form" onSubmit={e => void submitGrant(e)}>
              <label className="field-label">
                {mode === 'desk'
                  ? hostedDemo ? 'Demo access code or operator token' : 'Operator grant'
                  : hostedDemo ? 'Demo access code or participant token' : 'Participant token'}
                <div className="input-wrap">
                  <span className="input-icon"><IconLock size={15} /></span>
                  <input
                    className="input with-icon"
                    autoFocus
                    type="password"
                    autoComplete="off"
                    placeholder={hostedDemo || mode === 'desk' ? 'Enter credential' : 'Paste 43-character token'}
                    value={draftGrant}
                    onChange={e => setDraftGrant(e.target.value)}
                    required
                  />
                </div>
              </label>
              <button className="btn btn-primary btn-lg" disabled={loading}>
                {loading ? <><span className="spinner" /> Connecting…</> : <>Connect <IconArrowRight size={15} /></>}
              </button>
            </form>

            <div className="auth-meta">
              <IconShield size={15} />
              <span>
                Role-scoped sessions are stored in memory only, expire automatically in PostgreSQL,
                and can be revoked immediately. No real customer outreach is enabled.
              </span>
            </div>
          </div>
        </main>
      </div>
    );
  }

  /* ---- Authenticated Enterprise Shell ---- */
  return (
    <div className="app">
      <aside className="sidebar">
        <div className="sidebar-head">
          <BrandMark light subtitle="Exception Desk" />
        </div>

        <nav className="side-group" aria-label="Primary navigation">
          <div className="side-label">Workspace</div>
          <button className={mode === 'desk' ? 'nav active' : 'nav'} onClick={() => setMode('desk')}>
            <IconGrid size={16} />
            <span>Operations</span>
            {desk && <span className="nav-count">{desk.metrics.unresolved}</span>}
          </button>
          <button className={mode === 'customer' ? 'nav active' : 'nav'} onClick={() => setMode('customer')}>
            <IconMessage size={16} />
            <span>Customer chat</span>
          </button>
        </nav>

        <div className="side-bottom">
          <div className="side-status">
            <span className="dot" aria-hidden="true" />
            <span>{hostedDemo ? 'Hosted synthetic demo' : 'Controlled local'}</span>
          </div>
          <small>No real outreach enabled · Official TMS writes disabled</small>
        </div>
      </aside>

      <div className="workspace">
        <header className="topbar">
          <div className="crumb">
            <span>Last mile</span>
            <span className="crumb-sep">/</span>
            <strong>{mode === 'desk' ? 'Operations' : 'Customer'}</strong>
          </div>
          <div className="top-actions">
            <span className="env-tag ok">SYNTHETIC DATA</span>
            {mode === 'desk' && deskReadOnly && <span className="env-tag">JUDGE VIEW</span>}
            {grant && (
              <button className="btn btn-ghost" onClick={signOut}>
                <IconLogOut size={14} /> Sign out
              </button>
            )}
          </div>
        </header>

        <main className="content">
          {mode === 'customer' && customerToken ? (
            <CustomerChat
              token={customerToken}
              hostedDemo={hostedDemo}
              onExit={() => { setCustomerToken(''); setMode('desk'); }}
            />
          ) : (
            <>
              <section className="page-head">
                <div>
                  <span className="eyebrow">Last-mile control</span>
                  <h1>Exceptions &amp; recovery</h1>
                  <p>Prioritize uncertain instructions, contact suppression, and overdue delivery work.</p>
                </div>
                <div className="page-actions">
                  <button className="btn btn-secondary" onClick={() => void load()} disabled={loading}>
                    <IconRefresh size={14} /> Refresh
                  </button>
                  {!deskReadOnly && <button className="btn btn-primary" onClick={() => void runScan()} disabled={scanning}>
                    {scanning ? <><span className="spinner" /> Scanning…</> : <><IconLayers size={14} /> Sync NDR feed</>}
                  </button>}
                </div>
              </section>

              {error && (
                <div className="alert" role="alert" style={{ marginBottom: 14 }}>
                  <IconAlertTriangle size={15} />
                  <span>{error}</span>
                </div>
              )}

              {queueError && (
                <div className="alert" role="alert" style={{ marginBottom: 14 }}>
                  <IconAlertTriangle size={15} />
                  <span>{desk ? 'Showing stale case data. ' : 'Case data unavailable. '}{queueError}</span>
                </div>
              )}

              <div className="feed-bar">
                <span className={'feed-dot ' + (desk?.scanState === 'COMPLETE' ? 'good' : 'warn')} aria-hidden="true" />
                <strong>Feed {desk?.scanState ? formatLabel(desk.scanState) : 'unavailable'}</strong>
                <span>Feed updated {formatDate(desk?.scanUpdatedAt ?? null)} IST</span>
                {queueRefreshedAt && <span>Desk refreshed {formatDate(queueRefreshedAt)} IST</span>}
                {scan && <span>· {scan.seen} scanned / {formatLabel(scan.state)}</span>}
                <span className="feed-meta">AUTO-REFRESH 15S</span>
              </div>

              <section className="kpi-grid" aria-label="Operational metrics">
                <MetricCard
                  label="Eligible failures"
                  value={desk?.metrics.eligible}
                  hint="All matching failed deliveries"
                  tone="default"
                  icon={<IconActivity size={16} />}
                />
                <MetricCard
                  label="Verified dispositions"
                  value={desk?.metrics.verified}
                  hint="Independent effect evidence"
                  tone="ok"
                  icon={<IconCheckCircle size={16} />}
                />
                <MetricCard
                  label="Held / uncertain"
                  value={desk?.metrics.held}
                  hint="Requires reconciliation"
                  tone="warn"
                  icon={<IconAlertTriangle size={16} />}
                />
                <MetricCard
                  label="Open workload"
                  value={desk?.metrics.unresolved}
                  hint="Unresolved active cases"
                  tone="default"
                  icon={<IconClock size={16} />}
                />
              </section>

              <div className="stats-strip">
                <span>Accepted synthetic openings <b>{desk?.metrics.opened ?? '—'}</b></span>
                <span>Within 30 min <b>{desk ? `${desk.metrics.onTimeOpenings}/${desk.metrics.eligible}` : '—'}</b></span>
                <span>Replies <b>{desk?.metrics.replied ?? '—'}</b></span>
                <span>Booking proxy <b>{desk && desk.metrics.eligibleShipments > 0
                  ? `${(100 * desk.metrics.bookings / desk.metrics.eligibleShipments).toFixed(1)}% (${desk.metrics.bookings}/${desk.metrics.eligibleShipments})`
                  : 'Unavailable'}</b></span>
                <span>Median resolution <b>{desk?.metrics.medianMinutes == null ? 'Unavailable' : `${Math.round(desk.metrics.medianMinutes)} min`}</b></span>
                <span>Receipts <b>Unavailable</b></span>
              </div>

              <section className="workarea">
                {/* Exception Queue Panel */}
                <div className="panel">
                  <div className="panel-head">
                    <div>
                      <h2>Exception queue</h2>
                      <p>Sorted by risk, suppression state, and active workload.</p>
                    </div>
                    <span className="count-pill">{desk?.rows.length ?? 0} shown</span>
                  </div>

                  <div className="filters">
                    <label>
                      Case reference
                      <input placeholder="Search handle" value={search} onChange={e => filter(setSearch, e.target.value)} />
                    </label>
                    <label>
                      Reason
                      <select value={reason} onChange={e => filter(setReason, e.target.value)}>
                        <option value="">All reasons</option>
                        {['CUSTOMER_NOT_REACHABLE', 'ADDRESS_ISSUE', 'FUTURE_DELIVERY_REQUESTED', 'CUSTOMER_REFUSED', 'COD_NOT_READY'].map(v => (
                          <option key={v} value={v}>{formatLabel(v)}</option>
                        ))}
                      </select>
                    </label>
                    <label>
                      State
                      <select value={state} onChange={e => filter(setState, e.target.value)}>
                        <option value="">All states</option>
                        {['OPEN', 'HELD', 'SENDING', 'VERIFIED', 'SUPPRESSED', 'SUPPRESSION_DEBT', 'OVERDUE', 'INCIDENT', 'HUMAN_OWNER', 'REJECTED', 'CANCELLED'].map(v => (
                          <option key={v} value={v}>{formatLabel(v)}</option>
                        ))}
                      </select>
                    </label>
                    <label>
                      Brand
                      <select value={brand} onChange={e => filter(setBrand, e.target.value)}>
                        <option value="">All brands</option>
                        <option>STANDARD</option>
                        <option>RESTRICTED</option>
                      </select>
                    </label>
                    <label>
                      Owner
                      <select value={owner} onChange={e => filter(setOwner, e.target.value)}>
                        <option value="">All owners</option>
                        <option>AUTOMATION</option>
                        <option>HUMAN</option>
                      </select>
                    </label>
                    <label>
                      Language
                      <select value={language} onChange={e => filter(setLanguage, e.target.value)}>
                        <option value="">All languages</option>
                        {['EN', 'HI', 'HINGLISH', 'TA'].map(v => <option key={v}>{v}</option>)}
                      </select>
                    </label>
                    <div className="filter-foot">
                      <button className="text-link" onClick={clearFilters}>Clear filters</button>
                    </div>
                  </div>

                  <div className="table-scroll">
                    {loading && !desk ? (
                      <SkeletonRows count={6} />
                    ) : (
                      <table>
                        <thead>
                          <tr>
                            <th>Case / brand</th>
                            <th>Reason</th>
                            <th>Status</th>
                            <th>Owner</th>
                          </tr>
                        </thead>
                        <tbody>
                          {desk?.rows.map(row => (
                            <tr key={row.id} className={selected === row.id ? 'selected' : ''}>
                              <td>
                                <button className="case-link" onClick={() => void inspect(row.id)}>
                                  {handle(row.id)}
                                </button>
                                <span className="cell-sub">{formatLabel(row.brand)}</span>
                              </td>
                              <td>{formatLabel(row.reason)}</td>
                              <td><StatusBadge value={row.status} /></td>
                              <td>
                                {formatLabel(row.owner)}
                                <span className="cell-sub">{row.language}</span>
                              </td>
                            </tr>
                          ))}
                        </tbody>
                      </table>
                    )}
                    {!desk?.rows.length && !loading && (
                      <div className="empty">{desk && !queueError ? 'No matching cases for current filters.' : 'Case data unavailable.'}</div>
                    )}
                  </div>

                  <div className="pagination">
                    <button className="btn btn-secondary btn-sm" disabled={offset === 0} onClick={() => setOffset(Math.max(0, offset - 50))}>
                      <IconChevronLeft size={13} /> Previous
                    </button>
                    <span>Page {Math.floor(offset / 50) + 1}</span>
                    <button className="btn btn-secondary btn-sm" disabled={desk?.nextOffset == null} onClick={() => setOffset(desk?.nextOffset ?? offset)}>
                      Next <IconChevronRight size={13} />
                    </button>
                  </div>
                </div>

                {/* Case Detail & Evidence Inspector */}
                <div className="panel detail-sticky">
                  {detail && selected ? (
                    <>
                      <div className="panel-head">
                        <div>
                          <span className="eyebrow">CASE {handle(selected)}</span>
                          <h2>Case evidence</h2>
                        </div>
                        <StatusBadge value={detail.actionState ?? detail.reply?.status ?? 'open'} />
                      </div>

                      <div className="detail-body">
                        <div className="summary-grid">
                          <div className="meta-cell"><span>Contact</span><strong>{formatLabel(detail.contactState)}</strong></div>
                          <div className="meta-cell"><span>Owner</span><strong>{formatLabel(detail.owner)}</strong></div>
                          <div className="meta-cell"><span>Latest revision</span><strong>Rev {detail.revision ?? detail.reply?.revision ?? 0}</strong></div>
                          <div className="meta-cell"><span>Language / brand</span><strong>{detail.language} · {detail.brand}</strong></div>
                          <div className="meta-cell"><span>Opt-out sync</span><strong>{formatLabel(detail.optOutSync)}</strong></div>
                          <div className="meta-cell"><span>Quota</span><strong>{formatLabel(detail.quotaState)}</strong></div>
                          <div className="meta-cell"><span>Failure observed</span><strong>{formatDate(detail.failureAt)}</strong></div>
                          <div className="meta-cell"><span>Next silence deadline</span><strong>{formatDate(detail.nextDue)}</strong></div>
                        </div>

                        <div className={`evidence-box ${evidenceTone(detail.actionState)}`}>
                          <div className="evidence-head">
                            <h3>Action and verification</h3>
                          </div>
                          <strong>{detail.actionKind ? formatLabel(detail.actionKind) : 'No action reserved'}</strong>
                          <p>{detail.reason ? formatLabel(detail.reason) : 'Awaiting valid current-revision authority.'}</p>
                          <div className="evidence-meta">
                            <span>Attributed effects: <b>{detail.effectCount ?? 'Unavailable'}</b></span>
                            <span>Verified at: {formatDate(detail.verifiedAt)}</span>
                          </div>
                        </div>

                        {!deskReadOnly && <div className="detail-actions">
                          <button
                            className="btn btn-primary btn-sm"
                            disabled={loading || detail.owner === 'HUMAN'}
                            onClick={() => void act('/claim', { expectedEpoch: detail.ownerEpoch })}
                          >
                            <IconUser size={13} /> Take ownership
                          </button>
                          <button
                            className="btn btn-secondary btn-sm"
                            disabled={loading || !['HELD', 'SENDING'].includes(detail.actionState ?? '')}
                            onClick={() => void act('/reconcile')}
                          >
                            <IconRefresh size={13} /> Read back
                          </button>
                          <button
                            className="btn btn-secondary btn-sm"
                            disabled={loading || detail.contactState === 'SUPPRESSED'}
                            onClick={() => void createCustomerSession()}
                          >
                            <IconMessage size={13} /> Customer session
                          </button>
                          {detail.owner === 'HUMAN' && (
                            <button
                              className="btn btn-secondary btn-sm"
                              disabled={loading || detail.contactState !== 'IN_SCOPE' || ['PENDING', 'SENDING', 'HELD', 'INCIDENT', 'VERIFIED'].includes(detail.actionState ?? '')}
                              onClick={() => void act('/question', { commandId: crypto.randomUUID(), expectedEpoch: detail.ownerEpoch, expectedRevision: detail.revision })}
                            >
                              Ask approved question
                            </button>
                          )}
                          {detail.contactState === 'SUPPRESSED' && (
                            <button
                              className="btn btn-secondary btn-sm"
                              disabled={loading || detail.optOutSync === 'VERIFIED'}
                              onClick={() => void act('/sync-opt-out')}
                            >
                              Check opt-out sync
                            </button>
                          )}
                        </div>}

                        <div className="section-block">
                          <h3>Choice and consent history</h3>
                          {detail.revisions?.length ? (
                            detail.revisions.map(rev => (
                              <div key={rev.revision} className="revision-row">
                                <b>Rev {rev.revision} · {formatLabel(rev.kind)}{rev.date ? ` · ${rev.date} ${formatLabel(rev.slot ?? '')}` : ''}</b>
                                <small>
                                  {rev.state ? formatLabel(rev.state) : 'Proposal only'} · Consent {rev.consentAt ? formatDate(rev.consentAt) : 'not recorded'} · Policy v{rev.policyVersion}
                                </small>
                              </div>
                            ))
                          ) : (
                            <p style={{ fontSize: 12, color: 'var(--muted)' }}>No choice recorded yet.</p>
                          )}
                        </div>

                        <div className="section-block">
                          <h3>Masked timeline</h3>
                          <div className="timeline-list">
                            {detail.timeline.map(event => (
                              <div key={event.sequence} className="timeline-row">
                                <div className="timeline-rail"><span className="timeline-node" aria-hidden="true" /></div>
                                <div className="timeline-content">
                                  <strong>{formatLabel(event.event)}</strong>
                                  <small>Revision {event.revision} · {formatDate(event.at)}</small>
                                </div>
                              </div>
                            ))}
                          </div>
                        </div>
                      </div>
                    </>
                  ) : detailLoading ? (
                    <div className="empty detail-empty">
                      <span className="spinner dark" />
                      <p>Loading case evidence…</p>
                    </div>
                  ) : (
                    <div className="empty detail-empty">
                      <div className="empty-icon"><IconFile size={20} /></div>
                      <h2>Select a case</h2>
                      <p>Inspect consent history, ownership boundaries, recovery state, and masked timeline evidence.</p>
                    </div>
                  )}
                </div>
              </section>
            </>
          )}
        </main>

        <footer className="workspace-footer">
          <span>
            <b>{hostedDemo ? 'Hosted synthetic environment' : 'Controlled local environment'}</b> · Physical delivery and prevented returns unavailable · {desk?.metrics.overdue ?? '—'} overdue · {desk?.metrics.human ?? '—'} assigned
          </span>
          {desk?.usage && (
            <span>
              Cost per booking proxy: <b>{desk.usage.costInr == null ? 'Unavailable' : desk.usage.costInr}</b> · {desk.usage.acceptedSyntheticMessages} synthetic messages · {desk.usage.tenantTmsReservations} TMS reservations · {desk.usage.providerCalls} provider calls
            </span>
          )}
        </footer>
      </div>
    </div>
  );
}

const CHAT_COPY: Record<'EN' | 'HI' | 'HINGLISH' | 'TA', {
  title: string; subtitle: string; close: string; support: string;
  placeholder: string; send: string; languageLabel: string; suggestionsLabel: string;
  confirmPrompt: string; confirmBtn: string; typing: string; you: string; desk: string;
  expiredTitle: string; expiredBody: string; expiredCta: string; verifying: string;
  note: string; retry: string; failed: string; quiet: string;
  suggestions: { label: string; text: string }[];
}> = {
  EN: {
    title: 'Delivery conversation', subtitle: 'Confirm a feasible delivery date and window, or choose a safe alternative.',
    close: 'Close session', support: 'Dellivery support', placeholder: 'Type your message…', send: 'Send',
    languageLabel: 'Language', suggestionsLabel: 'Quick replies',
    confirmPrompt: 'Explicit confirmation required to authorize this change.', confirmBtn: 'Confirm current recap',
    typing: 'Dellivery is responding…', you: 'You', desk: 'Dellivery',
    expiredTitle: 'Session expired or unavailable',
    expiredBody: 'This participant token has expired, been revoked, or is invalid. No further requests will be sent. Request a fresh token from the Operations desk to continue.',
    expiredCta: 'Enter a new token', verifying: 'Verifying session…',
    note: 'Guided delivery assistant · Deterministic policy engine (no live LLM)',
    retry: 'Retry', failed: 'Message not delivered.', quiet: 'Messages are paused because you opted out of contact.',
    suggestions: [
      { label: 'Why did it fail?', text: 'Why was my delivery unsuccessful?' },
      { label: 'Stop messages', text: 'Please stop messaging me.' },
    ],
  },
  HI: {
    title: 'डिलीवरी बातचीत', subtitle: 'उपलब्ध डिलीवरी तारीख और समय चुनें, या सुरक्षित विकल्प चुनें।',
    close: 'सत्र बंद करें', support: 'Dellivery सहायता', placeholder: 'अपना संदेश लिखें…', send: 'भेजें',
    languageLabel: 'भाषा', suggestionsLabel: 'त्वरित विकल्प',
    confirmPrompt: 'इस बदलाव की अनुमति देने के लिए स्पष्ट पुष्टि आवश्यक है।', confirmBtn: 'सारांश की पुष्टि करें',
    typing: 'Dellivery जवाब दे रहा है…', you: 'आप', desk: 'Dellivery',
    expiredTitle: 'सत्र समाप्त हो गया है',
    expiredBody: 'यह टोकन समाप्त, रद्द या अमान्य है। आगे कोई अनुरोध नहीं भेजा जाएगा। कृपया ऑपरेशंस डेस्क से नया टोकन लें।',
    expiredCta: 'नया टोकन दर्ज करें', verifying: 'सत्र की जाँच हो रही है…',
    note: 'निर्देशित डिलीवरी सहायक · निर्धारित नीति इंजन (कोई लाइव LLM नहीं)',
    retry: 'पुनः प्रयास करें', failed: 'संदेश नहीं भेजा जा सका।', quiet: 'संपर्क बंद होने के कारण संदेश रोके गए हैं।',
    suggestions: [
      { label: 'डिलीवरी क्यों रुकी?', text: 'मेरी डिलीवरी क्यों नहीं हुई?' },
      { label: 'संदेश बंद करें', text: 'मैसेज मत करो' },
    ],
  },
  HINGLISH: {
    title: 'Delivery conversation', subtitle: 'Available delivery date aur window choose karein, ya safe option batayein.',
    close: 'Session band karein', support: 'Dellivery support', placeholder: 'Apna message likhein…', send: 'Bhejein',
    languageLabel: 'Language', suggestionsLabel: 'Quick replies',
    confirmPrompt: 'Is change ko authorize karne ke liye explicit confirm zaroori hai.', confirmBtn: 'Recap confirm karein',
    typing: 'Dellivery reply kar raha hai…', you: 'Aap', desk: 'Dellivery',
    expiredTitle: 'Session expire ho gaya hai',
    expiredBody: 'Ye participant token expire, revoke ya invalid ho gaya hai. Aage koi request nahi bheji jayegi. Operations desk se naya token lein.',
    expiredCta: 'Naya token dalein', verifying: 'Session verify ho raha hai…',
    note: 'Guided delivery assistant · Deterministic policy engine (no live LLM)',
    retry: 'Retry', failed: 'Message deliver nahi hua.', quiet: 'Contact opt-out ke karan messages band hain.',
    suggestions: [
      { label: 'Fail kyu hui?', text: 'Delivery fail kyu hui?' },
      { label: 'Message band karo', text: 'message mat karo' },
    ],
  },
  TA: {
    title: 'விநியோக உரையாடல்', subtitle: 'ஏற்ற விநியோக தேதி மற்றும் நேரத்தைத் தேர்ந்தெடுக்கவும்.',
    close: 'அமர்வை மூடு', support: 'Dellivery உதவி', placeholder: 'உங்கள் செய்தியைத் தட்டச்சு செய்க…', send: 'அனுப்பு',
    languageLabel: 'மொழி', suggestionsLabel: 'விரைவு பதில்கள்',
    confirmPrompt: 'இந்த மாற்றத்தை அங்கீகரிக்க தெளிவான உறுதிப்படுத்தல் தேவை.', confirmBtn: 'சுருக்கத்தை உறுதி செய்',
    typing: 'Dellivery பதிலளிக்கிறது…', you: 'நீங்கள்', desk: 'Dellivery',
    expiredTitle: 'அமர்வு காலாவதியாகிவிட்டது',
    expiredBody: 'இந்த டோக்கன் காலாவதியாகிவிட்டது அல்லது ரத்து செய்யப்பட்டுள்ளது. புதிய டோக்கனைப் பெறவும்.',
    expiredCta: 'புதிய டோக்கனை உள்ளிடு', verifying: 'அமர்வு சரிபார்க்கப்படுகிறது…',
    note: 'வழிகாட்டப்பட்ட விநியோக உதவியாளர் · விதிமுறை அடிப்படையிலான இயந்திரம் (லைவ் LLM இல்லை)',
    retry: 'மீண்டும் முயற்சி', failed: 'செய்தி அனுப்பப்படவில்லை.', quiet: 'தொடர்பு நிறுத்தப்பட்டதால் செய்திகள் இடைநிறுத்தப்பட்டுள்ளன.',
    suggestions: [
      { label: 'ஏன் தோல்வியடைந்தது?', text: 'ஏன் விநியோகம் நடைபெறவில்லை?' },
      { label: 'செய்திகளை நிறுத்து', text: 'தொடர்பு கொள்ள வேண்டாம்' },
    ],
  },
};

type ChatMessage = { id: string; text: string; actor: 'customer' | 'desk'; failed?: boolean; commandId?: string; rawText?: string };

function invalidCustomerSession(error: unknown): boolean {
  return error instanceof ApiError && (error.status === 403 || error.status === 404);
}

function statusFallbackMessage(status: string, lang: string): string {
  const s = status.toUpperCase();
  if (s === 'HUMAN_OWNER') {
    return lang === 'HI' ? 'आपका मामला हमारी सहायता डेस्क को सौंप दिया गया है। हमारी टीम जल्द समीक्षा करेगी।'
      : lang === 'HINGLISH' ? 'Aapka case support desk ko transfer kar diya gaya hai. Team jald review karegi.'
      : lang === 'TA' ? 'இந்த வழக்கு எங்கள் உதவி அலுவலகத்திற்கு மாற்றப்பட்டுள்ளது. குழு விரைவில் பரிசீலிக்கும்.'
      : 'Your conversation is with our support desk. A team member will review it shortly.';
  }
  if (s === 'HELD' || s === 'PENDING') {
    return 'Your instruction is recorded and awaiting verification before confirmation.';
  }
  if (s === 'PROTECTED_HOLD') {
    return 'Protected storage is unavailable right now, so no delivery change was applied.';
  }
  return `Status updated: ${formatLabel(status)}.`;
}

function CustomerChat({ token, hostedDemo, onExit }: { token: string; hostedDemo: boolean; onExit: () => void }) {
  const [chat, setChat] = useState<Customer | null>(null);
  const [sessionState, setSessionState] = useState<'verifying' | 'active' | 'unavailable' | 'expired'>('verifying');
  const [messages, setMessages] = useState<ChatMessage[]>([]);
  const [input, setInput] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const [langSwitching, setLangSwitching] = useState(false);
  const [uiLangOverride, setUiLangOverride] = useState<'EN' | 'HI' | 'HINGLISH' | 'TA' | null>(null);
  const chatBody = useRef<HTMLDivElement>(null);
  const latestHumanMessage = useRef<number | null>(null);
  const inFlight = useRef(false);
  const invalid = useRef(false);
  const requestVersion = useRef(0);

  const serverLang: 'EN' | 'HI' | 'HINGLISH' | 'TA' =
    chat?.language === 'HI' || chat?.language === 'HINGLISH' || chat?.language === 'TA' ? chat.language : 'EN';
  const activeLang: 'EN' | 'HI' | 'HINGLISH' | 'TA' = uiLangOverride ?? serverLang;
  const copy = CHAT_COPY[activeLang] ?? CHAT_COPY.EN;

  useEffect(() => {
    let active = true;
    let initialized = false;
    invalid.current = false;
    let timer: ReturnType<typeof setInterval> | undefined;
    const stopPolling = () => { if (timer) { clearInterval(timer); timer = undefined; } };

    const refresh = async () => {
      if (invalid.current || inFlight.current) return;
      const version = ++requestVersion.current;
      try {
        const data = await call<Customer>('/customer/case', token, undefined, 'customer');
        if (!active || invalid.current || version !== requestVersion.current) return;
        setChat(data);
        setSessionState('active');
        if (data.opening && (!initialized || (data.messageSequence !== null && data.messageSequence !== latestHumanMessage.current))) {
          const text = data.opening;
          setMessages(old => [...old, { id: crypto.randomUUID(), text, actor: 'desk' }]);
          latestHumanMessage.current = data.messageSequence;
        }
        initialized = true;
      } catch (e) {
        if (!active || version !== requestVersion.current) return;
        if (invalidCustomerSession(e)) {
          invalid.current = true;
          stopPolling();
          setChat(null);
          setSessionState('expired');
          setError('');
          return;
        }
        setSessionState('unavailable');
      }
    };
    void refresh();
    timer = setInterval(() => { void refresh(); }, 10000);
    return () => { active = false; stopPolling(); };
  }, [token]);

  useEffect(() => {
    chatBody.current?.scrollTo({ top: chatBody.current.scrollHeight, behavior: 'smooth' });
  }, [messages, busy]);

  function markExpired() {
    invalid.current = true;
    requestVersion.current++;
    setChat(null);
    setSessionState('expired');
    setError('');
  }

  async function send(text: string, existingCommandId?: string, retryMsgId?: string, displayText?: string) {
    if (!text.trim() || sessionState !== 'active' || chat?.reply === null || inFlight.current || invalid.current) return;
    inFlight.current = true;
    requestVersion.current++;
    const commandId = existingCommandId ?? crypto.randomUUID();
    const displayed = displayText ?? (text.startsWith('address ') ? 'Protected address supplied' : text);
    setBusy(true);
    setError('');
    if (!retryMsgId) setInput('');
    const msgId = retryMsgId ?? crypto.randomUUID();
    setMessages(old =>
      retryMsgId
        ? old.map(m => (m.id === retryMsgId ? { ...m, failed: false } : m))
        : [...old, { id: msgId, text: displayed, actor: 'customer', commandId, rawText: text }]
    );
    let accepted = false;
    try {
      const reply = await call<Reply | null>('/customer/turns', token, { commandId, text }, 'customer');
      accepted = true;
      setMessages(old => old.map(m => m.id === msgId ? { ...m, rawText: undefined } : m));
      // A quiet receipt can mean STOP or desk ownership. Read back the actual state below.
      if (reply !== null) {
        const replyText = reply.message?.trim() || statusFallbackMessage(reply.status, activeLang);
        setMessages(old => [...old, { id: crypto.randomUUID(), text: replyText, actor: 'desk' }]);
      }
      const updated = await call<Customer>('/customer/case', token, undefined, 'customer');
      setChat(updated);
      setUiLangOverride(null);
    } catch (e) {
      if (invalidCustomerSession(e)) {
        markExpired();
        return;
      }
      if (accepted) {
        setSessionState('unavailable');
        return;
      }
      setMessages(old => old.map(m => (m.id === msgId ? { ...m, failed: true } : m)));
      setError((e as Error).message);
    } finally {
      inFlight.current = false;
      setBusy(false);
    }
  }

  async function switchLanguage(code: string) {
    if (sessionState !== 'active' || chat?.reply === null || inFlight.current || invalid.current || activeLang === code.toUpperCase()) return;
    inFlight.current = true;
    requestVersion.current++;
    setLangSwitching(true);
    setBusy(true);
    setError('');
    try {
      // Never inject raw "language ..." internal command into the customer transcript.
      const normalized = code.toUpperCase();
      if (normalized === 'EN' || normalized === 'HI' || normalized === 'HINGLISH' || normalized === 'TA') {
        setUiLangOverride(normalized);
      }
      const reply = await call<Reply | null>('/customer/turns', token, { commandId: crypto.randomUUID(), text: 'language ' + code }, 'customer');
      const updated = await call<Customer>('/customer/case', token, undefined, 'customer');
      setChat(updated);
      if (updated.reply && reply?.message) {
        setMessages(old => {
          const last = old[old.length - 1];
          if (last && last.actor === 'desk' && old.length === 1) {
            return [{ id: crypto.randomUUID(), text: reply.message!, actor: 'desk' }];
          }
          return [...old, { id: crypto.randomUUID(), text: reply.message!, actor: 'desk' }];
        });
      }
      setUiLangOverride(null);
    } catch (e) {
      setUiLangOverride(null);
      if (invalidCustomerSession(e)) {
        markExpired();
        return;
      }
      setError((e as Error).message);
    } finally {
      inFlight.current = false;
      setLangSwitching(false);
      setBusy(false);
    }
  }

  async function close() {
    if (inFlight.current) return;
    inFlight.current = true;
    requestVersion.current++;
    setBusy(true);
    try {
      await call('/customer/revoke', token, {}, 'customer');
      onExit();
    } catch (e) {
      if (invalidCustomerSession(e)) {
        onExit();
        return;
      }
      setError((e as Error).message);
      setBusy(false);
    } finally {
      inFlight.current = false;
    }
  }

  if (sessionState === 'expired') {
    return (
      <section className="chat-wrap">
        <div className="chat-expired-card">
          <div className="empty-icon"><IconLock size={20} /></div>
          <h2>{copy.expiredTitle}</h2>
          <p>{copy.expiredBody}</p>
          <button className="btn btn-primary" onClick={onExit}>
            {copy.expiredCta}
          </button>
        </div>
      </section>
    );
  }

  const isSuppressed = sessionState === 'active' && chat?.reply === null;

  return (
    <section className="chat-wrap">
      <div className="page-head" style={{ marginBottom: 4 }}>
        <div>
          <span className="eyebrow">Protected synthetic session</span>
          <h1>{copy.title}</h1>
          <p>{copy.subtitle}</p>
        </div>
        <button className="btn btn-secondary" disabled={busy} onClick={() => void close()}>
          {copy.close}
        </button>
      </div>

      <div className="chat-card">
        <div className="chat-head">
          <div className="chat-avatar" aria-hidden="true">D</div>
          <div className="chat-head-info">
            <b>{copy.support}</b>
            <small>
              {sessionState === 'active' && !isSuppressed && <span className="online-dot" aria-hidden="true" />}
              {hostedDemo ? 'Delivery assistant · Synthetic demo' : 'Delivery assistant · Local demo'}
            </small>
          </div>
          <span className="chat-lang-pill">
            <IconGlobe size={12} /> {activeLang}
          </span>
        </div>

        <div className="chat-status-strip">
          <span>
            {sessionState === 'verifying'
              ? copy.verifying
              : sessionState === 'unavailable'
                ? 'Connection interrupted · Rechecking'
              : isSuppressed
                ? 'Opted out · Messages paused'
                : 'Connected'}
          </span>
        </div>

        <div className="chat-body" ref={chatBody} aria-live="polite">
          {sessionState === 'verifying' && !messages.length && (
            <div className="chat-loading"><span className="spinner dark" /> <span>{copy.verifying}</span></div>
          )}
          {messages.map(msg => (
            <div key={msg.id} className={'msg-group ' + msg.actor}>
              <span className="msg-sender">{msg.actor === 'desk' ? copy.desk : copy.you}</span>
              <div className={'bubble ' + msg.actor + (msg.failed ? ' failed' : '')}>{msg.text}</div>
              {msg.failed && msg.rawText && (
                <div className="msg-failed-bar">
                  <span>{copy.failed}</span>
                  <button
                    className="text-link"
                    disabled={busy}
                    onClick={() => void send(msg.rawText!, msg.commandId, msg.id)}
                  >
                    {copy.retry}
                  </button>
                </div>
              )}
            </div>
          ))}
          {busy && !langSwitching && (
            <div className="msg-group desk">
              <span className="msg-sender">{copy.desk}</span>
              <div className="bubble desk typing"><span className="typing-dots"><i /><i /><i /></span> {copy.typing}</div>
            </div>
          )}
          {error && (
            <div className="alert danger" role="alert">
              <IconAlertTriangle size={15} />
              <span>{error}</span>
            </div>
          )}
        </div>

        {sessionState === 'active' && chat?.confirmation && (
          <div className="chat-confirm-bar">
            <span>{copy.confirmPrompt}</span>
            <button className="confirm-chat" disabled={busy} onClick={() => void send(chat.confirmation ?? '', undefined, undefined, copy.confirmBtn)}>
              {copy.confirmBtn}
            </button>
          </div>
        )}

        {sessionState === 'active' && !isSuppressed && (
          <div className="quick suggestions">
            <span className="quick-label">{copy.suggestionsLabel}</span>
            {copy.suggestions.map(s => (
              <button key={s.label} onClick={() => void send(s.text)} disabled={busy}>{s.label}</button>
            ))}
          </div>
        )}

        <div className="quick">
          <span className="quick-label">{copy.languageLabel}</span>
          {([['en', 'English'], ['hi', 'हिन्दी'], ['hinglish', 'Hinglish'], ['ta', 'தமிழ்']] as const).map(([code, lbl]) => (
            <button
              key={code}
              className={activeLang === code.toUpperCase() ? 'active' : ''}
              onClick={() => void switchLanguage(code)}
              disabled={busy || sessionState !== 'active' || isSuppressed}
            >
              {lbl}
            </button>
          ))}
        </div>

        <form className="chat-compose" onSubmit={e => { e.preventDefault(); void send(input); }}>
          <input
            className="input"
            aria-label="Message"
            value={input}
            maxLength={500}
            onChange={e => setInput(e.target.value)}
            placeholder={isSuppressed ? copy.quiet : copy.placeholder}
            disabled={busy || sessionState !== 'active' || isSuppressed}
          />
          <button className="btn btn-primary" disabled={busy || !input.trim() || sessionState !== 'active' || isSuppressed}>
            <IconSend size={14} /> {copy.send}
          </button>
        </form>
        <div className="chat-engine-note">
          {isLlmActive()
            ? 'Hybrid AI assistant · Gemini Layer A (redacted synthetic demo) · Deterministic authority'
            : copy.note}
        </div>
      </div>
    </section>
  );
}

void detectServerMode().then(hostedDemo => createRoot(document.getElementById('root')!).render(<App hostedDemo={hostedDemo} />));
