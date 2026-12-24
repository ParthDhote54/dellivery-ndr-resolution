import { useCallback, useEffect, useRef, useState } from 'react';
import { createRoot } from 'react-dom/client';
import type { FormEvent } from 'react';
import { call, detectServerMode, exchangeDemoSession, revokeHostedSession } from './api';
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
  const [draftGrant, setDraftGrant] = useState('');
  const [desk, setDesk] = useState<Desk | null>(null);
  const [selected, setSelected] = useState<string | null>(null);
  const [detail, setDetail] = useState<CaseView | null>(null);
  const [error, setError] = useState('');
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
    setLoading(true);
    try {
      const query = new URLSearchParams({ search, reason, state, brand, owner, language, offset: String(offset) });
      const data = await call<Desk>('/local/desk?' + query, grant);
      setDesk(data);
      setError('');
    } catch (e) {
      setError((e as Error).message);
    } finally {
      setLoading(false);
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
    if (mode === 'customer') {
      setCustomerToken(entered);
      setDraftGrant('');
      return;
    }
    setLoading(true);
    try {
      let sessionToken = entered;
      if (hostedDemo && !/^[A-Za-z0-9_-]{43}$/.test(entered)) {
        sessionToken = await exchangeDemoSession(entered);
      }
      const query = new URLSearchParams({ search, reason, state, brand, owner, language, offset: String(offset) });
      const data = await call<Desk>('/local/desk?' + query, sessionToken);
      setDesk(data);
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
    void revokeHostedSession(grant);
    setGrant('');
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
                aria-selected={mode === 'desk'}
                className={mode === 'desk' ? 'auth-tab active' : 'auth-tab'}
                onClick={() => { setMode('desk'); setError(''); setDraftGrant(''); }}
              >
                <IconGrid size={14} /> Operations
              </button>
              <button
                type="button"
                role="tab"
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
                  : 'Participant token'}
                <div className="input-wrap">
                  <span className="input-icon"><IconLock size={15} /></span>
                  <input
                    className="input with-icon"
                    autoFocus
                    type="password"
                    autoComplete="off"
                    placeholder={mode === 'desk' ? 'Enter credential' : 'Paste 43-character token'}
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
                  <button className="btn btn-primary" onClick={() => void runScan()} disabled={scanning}>
                    {scanning ? <><span className="spinner" /> Scanning…</> : <><IconLayers size={14} /> Sync NDR feed</>}
                  </button>
                </div>
              </section>

              {error && (
                <div className="alert" role="alert" style={{ marginBottom: 14 }}>
                  <IconAlertTriangle size={15} />
                  <span>{error}{desk ? ' · Previous data may be stale.' : ''}</span>
                </div>
              )}

              <div className="feed-bar">
                <span className={'feed-dot ' + (desk?.scanState === 'COMPLETE' ? 'good' : 'warn')} aria-hidden="true" />
                <strong>Feed {desk?.scanState ? formatLabel(desk.scanState) : 'unavailable'}</strong>
                <span>Last update {formatDate(desk?.scanUpdatedAt ?? null)} IST</span>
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
                <span>Booking proxy <b>{desk ? `${desk.metrics.bookings}/${desk.metrics.eligibleShipments}` : '—'}</b></span>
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
                      <div className="empty">{desk ? 'No matching cases for current filters.' : 'Case data unavailable.'}</div>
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

                        <div className="detail-actions">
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
                        </div>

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

function CustomerChat({ token, hostedDemo, onExit }: { token: string; hostedDemo: boolean; onExit: () => void }) {
  const [chat, setChat] = useState<Customer | null>(null);
  const [messages, setMessages] = useState<{ text: string; actor: 'customer' | 'desk' }[]>([]);
  const [input, setInput] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const chatBody = useRef<HTMLDivElement>(null);
  const latestHumanMessage = useRef<number | null>(null);

  useEffect(() => {
    let active = true;
    const refresh = async (initial: boolean) => {
      try {
        const data = await call<Customer>('/customer/case', token, undefined, 'customer');
        if (!active) return;
        setChat(data);
        if (data.opening && (initial || (data.messageSequence !== null && data.messageSequence !== latestHumanMessage.current))) {
          const text = data.opening;
          setMessages(old => (initial ? [{ text, actor: 'desk' }] : [...old, { text, actor: 'desk' }]));
          latestHumanMessage.current = data.messageSequence;
        }
      } catch (e) {
        if (active) setError((e as Error).message);
      }
    };
    void refresh(true);
    const timer = setInterval(() => { void refresh(false); }, 10000);
    return () => { active = false; clearInterval(timer); };
  }, [token]);

  useEffect(() => {
    chatBody.current?.scrollTo({ top: chatBody.current.scrollHeight, behavior: 'instant' });
  }, [messages]);

  async function send(text: string) {
    if (!text.trim()) return;
    setBusy(true);
    setError('');
    setInput('');
    const displayed = text.startsWith('address ') ? 'Protected address supplied' : text;
    setMessages(old => [...old, { text: displayed, actor: 'customer' }]);
    try {
      const reply = await call<Reply | null>('/customer/turns', token, { commandId: crypto.randomUUID(), text }, 'customer');
      if (reply?.message) setMessages(old => [...old, { text: reply.message ?? '', actor: 'desk' }]);
      setChat(await call<Customer>('/customer/case', token, undefined, 'customer'));
    } catch (e) {
      setError((e as Error).message);
    } finally {
      setBusy(false);
    }
  }

  async function close() {
    setBusy(true);
    try {
      await call('/customer/revoke', token, {}, 'customer');
      onExit();
    } catch (e) {
      setError((e as Error).message);
      setBusy(false);
    }
  }

  return (
    <section className="chat-wrap">
      <div className="page-head" style={{ marginBottom: 4 }}>
        <div>
          <span className="eyebrow">Protected synthetic session</span>
          <h1>Delivery conversation</h1>
          <p>Confirm a feasible delivery date and window, or choose a safe alternative.</p>
        </div>
        <button className="btn btn-secondary" disabled={busy} onClick={() => void close()}>
          Close session
        </button>
      </div>

      <div className="chat-card">
        <div className="chat-head">
          <div className="chat-avatar" aria-hidden="true">D</div>
          <div className="chat-head-info">
            <b>Dellivery support</b>
            <small>
              <span className="online-dot" aria-hidden="true" />
              {hostedDemo ? 'Hosted synthetic participant' : 'Local synthetic participant'}
            </small>
          </div>
          <span className="chat-lang-pill">
            <IconGlobe size={12} /> {chat?.language ?? 'EN'}
          </span>
        </div>

        <div className="chat-status-strip">
          <span>{chat?.reply ? formatLabel(chat.reply.status) : 'Session ready'}</span>
          {chat?.reply && <span>Revision {chat.reply.revision}</span>}
        </div>

        <div className="chat-body" ref={chatBody} aria-live="polite">
          {messages.map((msg, i) => (
            <div key={i} className={'msg-group ' + msg.actor}>
              <span className="msg-sender">{msg.actor === 'desk' ? 'Dellivery' : 'You'}</span>
              <div className={'bubble ' + msg.actor}>{msg.text}</div>
            </div>
          ))}
          {error && (
            <div className="alert danger" role="alert">
              <IconAlertTriangle size={15} />
              <span>{error}</span>
            </div>
          )}
        </div>

        {chat?.confirmation && (
          <div className="chat-confirm-bar">
            <span>Explicit confirmation required to authorize this change.</span>
            <button className="confirm-chat" disabled={busy} onClick={() => void send(chat.confirmation ?? '')}>
              Confirm current recap
            </button>
          </div>
        )}

        <div className="quick">
          <span className="quick-label">Language</span>
          <button onClick={() => void send('language en')} disabled={busy}>English</button>
          <button onClick={() => void send('language hi')} disabled={busy}>हिन्दी</button>
          <button onClick={() => void send('language hinglish')} disabled={busy}>Hinglish</button>
          <button onClick={() => void send('language ta')} disabled={busy}>தமிழ்</button>
        </div>

        <form className="chat-compose" onSubmit={e => { e.preventDefault(); void send(input); }}>
          <input
            className="input"
            aria-label="Message"
            value={input}
            onChange={e => setInput(e.target.value)}
            placeholder="Your message"
            disabled={busy || chat?.reply === null}
          />
          <button className="btn btn-primary" disabled={busy || !input.trim() || chat?.reply === null}>
            <IconSend size={14} /> Send
          </button>
        </form>
      </div>
    </section>
  );
}

void detectServerMode().then(hostedDemo => createRoot(document.getElementById('root')!).render(<App hostedDemo={hostedDemo} />));
