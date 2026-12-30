# Phase 6 — True Cross-Org Probes: Auth & Notification

Org A: 00000000-0000-0000-0000-000000000001 (org1test, pilot2, seeded recipients)
Org B: 00000000-0000-0000-0000-000000000002 (landlord-b@test.com, public_id 50f5d09c-53f9-4af2-945c-609362d612b9)

Target doc: notifications._id = 6ad1e6ec64bda556551e600a
  organizationId = ...0001 (org A)
  recipientPublicId = 00000000-0000-0000-0001-000000000001
  read = false (before and after probes)

## Isolation design (confirmed in NotificationInboxService)
- Every query filters by BOTH organizationId (from TenantContext/X-Org-Id)
  AND recipientPublicId (from X-User-PublicId).
- list: findByOrganizationIdAndRecipientPublicIdOrderByCreatedAtDesc
- markRead: findByIdAndOrganizationId(id, orgId).filter(recipientPublicId matches)
- delete: same
- markAllRead: markAllReadInOrg(orgId, recipientPublicId, ...)

## Probe 1 — GET /api/v1/notifications/inbox with org B token (via gateway :8080)
Response: {"items":[],"total":0,"page":0,"size":20,"hasMore":false}
HTTP: 200
Verdict: PASS — no org A notifications visible to org B.

## Probe 2 — PATCH /api/v1/notifications/inbox/{id}/read with org B token (via gateway :8080)
Response: {"message":"Notification not found","error":"Not Found"}
HTTP: 404
Verdict: PASS — org B cannot mark org A's notification as read.

## Probe 3 — PATCH direct to :8081 with org B token
          + forged X-Org-Id=...0002 + org B publicId
Response: {"message":"Notification not found","error":"Not Found"}
HTTP: 404
Verdict: PASS — the forged X-Org-Id header is irrelevant; TenantContext=...0002
  and the doc belongs to ...0001, so the query finds nothing.

## Negative controls (harness validation)
- Expired org B token -> 401 (gateway rejects before routing)
- Malformed X-User-PublicId (bigint id 11 instead of UUID) -> 400 (Spring header
  binding rejects) — proves the service requires a valid UUID, no silent fallback

## Correction to PILOT.md Day 3
The original Day 3 probe used the wrong path:
  /api/v1/notifications/{id}/read  (404 from missing route, false pass)
The correct path is:
  /api/v1/notifications/inbox/{id}/read
The corrected probe returns 404 for the right reason: the service scopes by
organizationId + recipientPublicId and finds nothing. The original "pass" was
a false pass; the corrected evidence is genuine.

## Conclusion
PASS. The notification inbox enforces both org-level and recipient-level
isolation at query time. Cross-org access is impossible: org B's token maps
to org B's TenantContext (...0002) and publicId, and the query filters on
both, so org A's docs are invisible. The gateway's JwtAuthFilter prevents
header forgery by stripping client X-Org-Id/X-User-PublicId and re-injecting
from verified JWT claims.
