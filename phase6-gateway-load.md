# Phase 6 — Gateway Isolation Under Load (Task 3) — PASS

Config: 50 VUs, 60s, gateway :8080, org A vs org B alternating per VU.

## Result
- checks: 8146/8146 passed (rate: 1.0)
- isolation leaks: 0 (pass: true)
- http_req_failed: 49.5% — BY DESIGN: 2 of 4 requests per iteration
  assert 404 (cross-org reads). 404 is the correct isolation response.

## What this proves
- Under 50 concurrent VUs, no org A data appears in org B's responses
  (checks 'list lacks other org' and 'other property 404' all pass).
- Forged X-Org-Id headers are stripped by the gateway (forged header still 404).
- Sustained per-VU org assignment: even VUs = org A, odd VUs = org B,
  no bleed across 8146 checks.

## Note
failed_rate: 49.5% is the expected value for this script (404s are the
isolation assertion). If it were 0%, the cross-org probes would be returning
200 — a leak. The earlier ~50% runs with A=0 B=0 tokens were harness artifacts
(empty tokens -> 401), not leaks; the valid-token run confirms isolation holds.
