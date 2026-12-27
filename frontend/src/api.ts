export type Reply = { status: string; revision: number; message: string | null };
export type TimelineEvent = { sequence: number; event: string; revision: number; at: string };
export type CaseView = {
  reply: Reply | null; contactState: string; owner: string; optOutSync: string;
  actionState: string | null; reason: string | null; verifiedAt: string | null;
  effectCount: number | null; timeline: TimelineEvent[]; revision: number; ownerEpoch: number;
  language: string; brand: string; quotaState: string; actionKind: string | null;
  revisions: {revision:number;kind:string;date:string|null;slot:string|null;policyVersion:number;state:string|null;consentAt:string|null;verifiedAt:string|null}[];
  failureAt:string; nextDue:string|null;
};
export type Row = {
  id: string; reason: string; brand: string; language: string; owner: string; status: string;
  contactState: string; updatedAt: string; openedAt: string | null; deadline: string | null;
};
export type Metrics = {
  eligible: number; opened: number; replied: number; verified: number; bookings: number;
  unresolved: number; held: number; overdue: number; human: number; medianMinutes: number | null;
  eligibleShipments:number; onTimeOpenings:number;
};
export type Desk = { rows: Row[]; metrics: Metrics; scanState: string; scanUpdatedAt: string | null; nextOffset: number | null;
  usage: {acceptedSyntheticMessages:number;tenantTmsReservations:number;providerCalls:number;costInr:number|null;denominator:string;denominatorCount:number;costState:string} };
export type Scan = { id: string; state: string; nextPage: number; seen: number };
export type Customer = { reply: Reply | null; language: string; opening: string | null; confirmation: string | null; messageSequence:number|null };
let hostedDemo = false;
let llmActive = false;
export function isLlmActive(): boolean { return llmActive; }
export async function detectServerMode(): Promise<boolean> {
  try {
    const response = await fetch('/ui/mode', {cache: 'no-store'});
    const result: unknown = response.ok ? await response.json() : null;
    hostedDemo = typeof result==='object' && result!==null && 'mode' in result && result.mode==='HOSTED_SYNTHETIC';
    llmActive = typeof result==='object' && result!==null && 'llmActive' in result && result.llmActive===true;
  } catch { hostedDemo = false; llmActive = false; }
  return hostedDemo;
}
type DemoPortal = 'OPERATIONS' | 'CUSTOMER';
type DemoRole = 'OPS_VIEW' | 'OPS_ACTION' | 'CUSTOMER';

export async function exchangeDemoSession(accessCode: string, portal: DemoPortal): Promise<{token: string; role: DemoRole}> {
  const response = await fetch('/ui/demo-session', {
    method: 'POST',
    headers: {'Content-Type': 'application/json'},
    body: JSON.stringify({accessCode, portal}),
    cache: 'no-store'
  });
  if (response.status === 403) throw new Error('Access denied. Check the demo access code and try again.');
  if (response.status === 429) throw new Error('The demo has reached its session limit. Please try again later.');
  if (!response.ok) throw new Error('Could not start demo session (' + response.status + ').');
  const data = await response.json() as {token?: unknown; role?: unknown};
  const validRole = portal === 'CUSTOMER' ? data.role === 'CUSTOMER' : data.role === 'OPS_VIEW' || data.role === 'OPS_ACTION';
  if (typeof data.token !== 'string' || !/^[A-Za-z0-9_-]{43}$/.test(data.token) || !validRole) {
    throw new Error('Invalid session response.');
  }
  return {token: data.token, role: data.role as DemoRole};
}
export async function revokeHostedSession(token: string): Promise<void> {
  if (!hostedDemo || !token) return;
  try { await fetch('/ops/v1/session/revoke', {method: 'POST', headers: {'Authorization': 'Bearer ' + token}, cache: 'no-store'}); }
  catch { /* best-effort logout */ }
}
export class ApiError extends Error {
  readonly status: number;
  constructor(status: number, message: string) {
    super(message);
    this.status = status;
  }
}
export async function call<T>(path: string, token: string, body?: unknown, role: 'ops' | 'customer' = 'ops'): Promise<T> {
  const target = hostedDemo && role==='ops' && path.startsWith('/local/') ? '/ops/v1/'+path.slice('/local/'.length) : path;
  const credential: Record<string,string> = role==='customer' ? {'X-Dellivery-Customer':token} : hostedDemo ? {'Authorization':'Bearer '+token} : {'X-Dellivery-Grant':token};
  let response: Response;
  try {
    response = await fetch(target, {
      method: body === undefined ? 'GET' : 'POST',
      headers: {...credential, ...(body === undefined ? {} : {'Content-Type':'application/json'}) },
      body: body === undefined ? undefined : JSON.stringify(body), cache: 'no-store'
    });
  } catch {
    throw new ApiError(0, 'Network error. Please check your connection and retry.');
  }
  if (!response.ok) throw new ApiError(response.status, response.status === 403 ? (role === 'customer' ? 'This conversation link has expired, been revoked, or is invalid.' : 'Access denied. Verify your session and role.') : response.status === 409 ? 'The case changed. Refresh before trying again.' : response.status === 503 ? 'Service busy or unavailable. Please retry in a moment.' : 'Request could not be completed (' + response.status + ').');
  if(response.status === 204) return null as T;
  return response.json() as Promise<T>;
}
