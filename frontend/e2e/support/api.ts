/**
 * Calls to the gateway from the test process: sign-in tokens, and the set-up a workflow needs before its
 * first screen (users, prices, catalogues). Workflows themselves are driven through the browser.
 */
export const GATEWAY = process.env['E2E_GATEWAY'] ?? 'http://localhost:8080';
export const ORG = 'SELAM';
/** Every test user's password once the first-sign-in change is done. Test data only. */
export const PASS = 'workstation pass phrase 2027';

export interface Reply<T = any> { status: number; json: { data: T; error?: { code: string; message: string } } | null }

export async function api<T = any>(method: string, path: string, token?: string | null, body?: unknown): Promise<Reply<T>> {
  const res = await fetch(GATEWAY + path, {
    method,
    headers: { 'Content-Type': 'application/json', ...(token ? { Authorization: 'Bearer ' + token } : {}) },
    body: body === undefined ? undefined : JSON.stringify(body)
  });
  return { status: res.status, json: await res.json().catch(() => null) };
}

/** The call, insisting on a 2xx answer. */
export async function ok<T = any>(method: string, path: string, token?: string | null, body?: unknown): Promise<T> {
  const r = await api<T>(method, path, token, body);
  if (r.status < 200 || r.status >= 300) throw new Error(`${method} ${path} answered ${r.status}: ${JSON.stringify(r.json)}`);
  return r.json!.data;
}

export const sleep = (ms: number) => new Promise((r) => setTimeout(r, ms));

/**
 * Retries until the call succeeds. Services learn of facilities, staff, prices and catalogue entries from
 * Kafka, a moment after the owning service commits; a set-up step waits for that rather than sleeping blindly.
 */
export async function eventually<T>(what: string, attempt: () => Promise<T | undefined | null | false>, seconds = 45): Promise<T> {
  let last: unknown;
  for (let i = 0; i < seconds * 2; i++) {
    try {
      const v = await attempt();
      if (v) return v as T;
    } catch (e) {
      last = e;
    }
    await sleep(500);
  }
  throw new Error(`timed out waiting for ${what}${last ? ': ' + (last as Error).message : ''}`);
}

const tokens = new Map<string, { token: string; at: number }>();

/** A fresh enough access token for the user. */
export async function login(username: string, password = PASS): Promise<string> {
  const cached = tokens.get(username);
  if (cached && Date.now() - cached.at < 4 * 60_000) return cached.token;
  const r = await api('POST', '/api/v1/auth/login', null, { organizationCode: ORG, username, password });
  if (r.status !== 200) throw new Error(`login ${username} answered ${r.status}: ${JSON.stringify(r.json)}`);
  tokens.set(username, { token: r.json!.data.accessToken, at: Date.now() });
  return r.json!.data.accessToken;
}

/** Today in Addis Ababa, where the test hospitals are, as yyyy-mm-dd. */
export function clinicToday(): string {
  return new Intl.DateTimeFormat('en-CA', { timeZone: 'Africa/Addis_Ababa' }).format(new Date());
}

const letters = 'abcdefghijklmnopqrstuvwxyz';

/**
 * A family name no earlier run used, so every run registers new patients and finds only its own:
 * "Tadesse" becomes "Tadessekqbz". Letters only, as a name allows.
 */
export function unique(name: string): string {
  let n = Date.now() * 100 + Math.floor(Math.random() * 100);
  let tag = '';
  for (let i = 0; i < 6; i++) { tag += letters[n % 26]; n = Math.floor(n / 26); }
  return name + tag;
}

/** A mobile number of the Ethiopian form, random so the duplicate check does not match earlier runs. */
export function mobile(): string {
  return '09' + String(Math.floor(Math.random() * 1e8)).padStart(8, '0');
}

export interface PatientInput { first: string; father: string; grandfather: string; dateOfBirth: string; sex: 'MALE' | 'FEMALE' }

/** Registers a patient at a facility through the API, for workflows that start after registration. */
export async function registerPatient(token: string, facilityId: string, p: PatientInput): Promise<{ id: string; fullName: string }> {
  const created = await ok('POST', '/api/v1/patients', token, {
    firstName: p.first, middleName: p.father, lastName: p.grandfather, dateOfBirth: p.dateOfBirth, dateOfBirthEstimated: false,
    sex: p.sex, phone: mobile(), primaryFacilityId: facilityId, consentToShareAcrossBranches: false, consentToSms: false
  });
  return { id: created.id, fullName: `${p.first} ${p.father} ${p.grandfather}` };
}

/** Collects one laboratory order's specimen, with the identity check answered by name and date of birth. */
export async function collectSpecimen(token: string, patientId: string, orderId: string, dateOfBirth: string): Promise<string> {
  const [taken] = await ok<any[]>('POST', '/api/v1/lab/collection', token, { patientId, orderIds: [orderId],
    identity: { nameConfirmed: true, confirmedBy: 'PATIENT', dateOfBirth } });
  return taken.barcode;
}

/**
 * The patient checks in at the clinic with a walk-in ticket, then the doctor
 * opens the consultation for it. The clinical service learns of the ticket
 * from the queue's events, which puts the doctor in the patient's care team,
 * so the start is retried until the ticket has arrived.
 */
export async function consult(deskToken: string, doctorToken: string, departmentId: string, patientId: string): Promise<any> {
  const ticket = await ok('POST', `/api/v1/clinics/${departmentId}/queue`, deskToken, { patientId });
  return eventually('the consultation opens once the ticket has reached the clinical service', async () => {
    const r = await api('POST', '/api/v1/encounters', doctorToken, { patientId, ticketId: ticket.id });
    if (r.status < 300) return r.json!.data;
    if (r.json?.error?.code !== 'CARE_RELATIONSHIP_REQUIRED') throw new Error(`consultation refused: ${r.status} ${JSON.stringify(r.json)}`);
    return undefined;
  });
}
