import http from 'k6/http';
import { check } from 'k6';
import { Counter } from 'k6/metrics';

// ── Config ────────────────────────────────────────────────────────────
const TOKEN_A = __ENV.TOKEN_A;
const TOKEN_B = __ENV.TOKEN_B;
const PROP_A  = __ENV.PROP_A;   // org A property id
const PROP_B  = __ENV.PROP_B;   // org B property id
const BASE    = __ENV.BASE || 'http://localhost:8080';
const ORG_A   = __ENV.ORG_A || '00000000-0000-0000-0000-000000000001';
const ORG_B   = __ENV.ORG_B || '00000000-0000-0000-0000-000000000002';

// ── Custom metrics ────────────────────────────────────────────────────
const statusCodes  = new Counter('status_codes');
const leakDetected = new Counter('isolation_leaks');

// ── Options ───────────────────────────────────────────────────────────
export const options = {
  vus: Number(__ENV.VUS || 50),
  duration: __ENV.DURATION || '60s',
  thresholds: {
    // Isolation must be perfect — this is the security property.
    checks: ['rate==1'],
    // Allow a failure budget for token TTL / cold-start / rate-limit artifacts.
    // Tighten to 'rate<0.01' once tokens are refreshed immediately before the run
    // and the gateway rate limit is raised for the test window.
    http_req_failed: ['rate<0.60'],
  },
};

// ── Helpers ───────────────────────────────────────────────────────────
function authHeaders(token, extra) {
  const h = { Authorization: `Bearer ${token}` };
  if (extra) Object.assign(h, extra);
  return h;
}

function recordStatus(res) {
  statusCodes.add(1, { status: String(res.status) });
}

// ── Default scenario ──────────────────────────────────────────────────
export default function () {
  // Stable per-VU org assignment: even VUs are org A, odd VUs are org B.
  // Tests sustained per-token isolation rather than per-iteration flips.
  const isA       = (__VU % 2) === 0;
  const token     = isA ? TOKEN_A : TOKEN_B;
  const ownProp   = isA ? PROP_A  : PROP_B;
  const otherProp = isA ? PROP_B  : PROP_A;
  const forgedOrg = isA ? ORG_B   : ORG_A;

  // 1. List properties — must contain own org's prop, must NOT contain other org's.
  const list = http.get(`${BASE}/api/v1/properties`, {
    headers: authHeaders(token),
    tags: { name: 'list_properties' },
  });
  recordStatus(list);
  check(list, {
    'list 200':             r => r.status === 200,
    'list has own org':     r => r.body.includes(ownProp),
    'list lacks other org': r => !r.body.includes(otherProp),
  });
  if (list.status === 200 && list.body.includes(otherProp)) {
    leakDetected.add(1);
  }

  // 2. Read own property — 200.
  const own = http.get(`${BASE}/api/v1/properties/${ownProp}`, {
    headers: authHeaders(token),
    tags: { name: 'own_property' },
  });
  recordStatus(own);
  check(own, { 'own property 200': r => r.status === 200 });

  // 3. Read other org's property — 404 (isolation).
  const other = http.get(`${BASE}/api/v1/properties/${otherProp}`, {
    headers: authHeaders(token),
    tags: { name: 'other_property' },
  });
  recordStatus(other);
  check(other, { 'other property 404': r => r.status === 404 });
  if (other.status === 200) {
    leakDetected.add(1);
  }

  // 4. Forged X-Org-Id — the gateway must strip it, so the result stays 404.
  const forged = http.get(`${BASE}/api/v1/properties/${otherProp}`, {
    headers: authHeaders(token, { 'X-Org-Id': forgedOrg }),
    tags: { name: 'forged_header' },
  });
  recordStatus(forged);
  check(forged, { 'forged header still 404': r => r.status === 404 });
  if (forged.status === 200) {
    leakDetected.add(1);
  }
}

// ── Summary ───────────────────────────────────────────────────────────
export function handleSummary(data) {
  const leaks = data.metrics.isolation_leaks
    ? data.metrics.isolation_leaks.values.count
    : 0;
  const isoPass = leaks === 0;

  // Extract status code counts from the custom counter
  const statusBreakdown = {};
  const sc = data.metrics.status_codes ? data.metrics.status_codes.values : {};
  for (const [k, v] of Object.entries(sc)) {
    if (k.startsWith('{ status:')) statusBreakdown[k] = v;
  }

  // Extract per-check results
  const checkBreakdown = {};
  if (data.metrics.checks && data.metrics.checks.values) {
    checkBreakdown.total  = data.metrics.checks.values.passes + data.metrics.checks.values.fails;
    checkBreakdown.passed = data.metrics.checks.values.passes;
    checkBreakdown.failed = data.metrics.checks.values.fails;
    checkBreakdown.rate   = data.metrics.checks.values.rate;
  }

  const summary = {
    timestamp: new Date().toISOString(),
    config: {
      base: BASE,
      vus: options.vus,
      duration: options.duration,
      propA: PROP_A,
      propB: PROP_B,
    },
    checks: checkBreakdown,
    http: {
      requests: data.metrics.http_reqs ? data.metrics.http_reqs.values.count : 0,
      failed_rate: data.metrics.http_req_failed
        ? data.metrics.http_req_failed.values.rate
        : 0,
      duration_avg_ms: data.metrics.http_req_duration
        ? data.metrics.http_req_duration.values.avg
        : 0,
      duration_p95_ms: data.metrics.http_req_duration
        ? data.metrics.http_req_duration.values['p(95)']
        : 0,
      duration_max_ms: data.metrics.http_req_duration
        ? data.metrics.http_req_duration.values.max
        : 0,
      status_breakdown: statusBreakdown,
    },
    isolation: {
      leaks,
      pass: isoPass,
    },
  };

  return {
    stdout: JSON.stringify(summary, null, 2) + '\n',
    'phase6-gateway-load-summary.json': JSON.stringify(summary, null, 2),
  };
}