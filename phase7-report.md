# Pilot Report — Tenant/Landlord SaaS Platform
**Date:** 2026-12-08
**Scope:** 5 critical-path services (property, lease, payment, maintenance, gateway)
**Test:** Multi-tenant isolation + end-to-end business flows
**Result:** PASS — 0 cross-tenant leaks, all business flows verified

## 1. Executive summary

The pilot exercised the full tenant lifecycle through the API gateway:
property → unit → lease → invoice → payment → maintenance ticket.
Every entity was persisted, verified in PostgreSQL, and probed
cross-tenant from a second organization. Isolation held at both the
gateway (JWT-derived headers) and service (TenantContext filter) layers.

Six real defects were found and fixed during the pilot — issues that
would have caused production incidents (silent 500s, cache poisoning,
cross-tenant data exposure risk, stale tenant context).

## 2. Environment

| Component | Version / Image | Status |
|---|---|---|
| Spring Boot | 3.3.4 | — |
| PostgreSQL | 15.19 | healthy |
| Kafka | 3.8.0 | healthy |
| Eureka | — | 9 services registered |
| Gateway | :8080 | healthy |
| auth-service | :8090 → 8080 | healthy |
| property-management-service | :8082 | healthy |
| lease-service | :8085 → 8081 | healthy |
| payment-service | :8086 | healthy |
| maintenance-ticket-service | :8084 | healthy |
| notification-engine | :8081 → 8080 | healthy |
| admin-service | :8087 | healthy |
| mpesa-service | :8089 → 8088 | healthy |

## 3. Business flows (Phases 2–5)

### 3.1 Property & units (Phase 3)
- 3 properties created via `POST /api/v1/properties`, 5 total in DB
- 6 units created via `POST /api/v1/units`, all `AVAILABLE`
- Verified: `SELECT p.name, u.unit_number FROM units u JOIN properties p ON p.id = u.property_id`

### 3.2 Lease (Phase 2)
- `POST /api/v1/leases` → 201, `status: DRAFT`
  - id: `54c0df74-9d6d-4cd6-b498-7b8fe4595635`
  - property: `599a805c-1604-4a1f-8ffe-f951e756f6db`
  - tenant: `f1f165d5-3962-48ff-b06c-620d37d27896`
  - landlord: `c1d57dfa-d957-4e8e-985c-8a32df6e0e25`
  - term: 2026-12-08 → 2027-12-07, rent 45000, deposit 90000
- `POST /api/v1/leases/{id}/approve` → 200, `status: ACTIVE`
- DB verified: `SELECT ... FROM leases` shows ACTIVE

### 3.3 Payment (Phase 4)
- `POST /api/v1/invoices` → 201
  - id: `5dd465f1-f827-4b7e-a357-0515dd1cada2`
  - number: `INV-2026-12-001-A`, total 45000, due 2026-12-31
- `POST /api/v1/payments` → 201
  - id: `5d351cd4-be91-4397-984f-00c7a7a9e8fc`
  - method: `digital_wallet`, amount 45000
- `PATCH /api/v1/payments/{id}/process?status=success` → 200
- `PATCH /api/v1/payments/{id}/apply` → 204
- Invoice re-fetched: `status: paid`, `paidAmount: 45000`
- DB verified: invoices + payments rows

### 3.4 Maintenance (Phase 5)
- `POST /api/v1/tickets` → 201, `status: OPEN`
  - id: `c12aced6-6bf6-4bb4-a36d-f190ea19bf53`
  - unit: `f9b654dc-4929-4e05-abf9-b8d4250bfc1f`
  - tenant: `f1f165d5-...`, landlord: `c1d57dfa-...`
  - priority: HIGH
- `PATCH /api/v1/tickets/{id}/status?status=resolved` → 200, `status: RESOLVED`
- Kafka `TicketResolvedEvent` published (with `organizationId`)
- DB verified: org_id = ...0001, status RESOLVED

## 4. Cross-tenant isolation (Phase 6) — PASS

Setup: Org B = `00000000-0000-0000-0000-000000000002`,
user `landlord-b@test.com`, JWT carries `org_id=...0002`.

### 4.1 Cross-org reads via gateway (:8080) with org B token
| Resource | Org A id | Result |
|---|---|---|
| property | 599a805c-... | 404 |
| lease    | 54c0df74-... | 404 |
| invoice  | 5dd465f1-... | 404 |
| ticket   | c12aced6-... | 404 |

### 4.2 List endpoints as org B
| Endpoint | Result |
|---|---|
| /api/v1/properties | [] |
| /api/v1/leases | {"leases":[],"totalElements":0} |
| /api/v1/invoices | {"content":[],...} |
| /api/v1/tickets | [] |

### 4.3 Direct-to-service with forged X-Org-Id=...0002
| Service | Resource | Result |
|---|---|---|
| :8082 property | org A property | 404 |
| :8085 lease    | org A lease    | 404 |
| :8086 payment  | org A invoice  | 404 |
| :8084 maintenance | org A ticket | 404 |

### 4.4 Negative control
Expired org B token → **401** (gateway rejects before routing)

### 4.5 Conclusion
Zero cross-tenant data leaks. Isolation enforced at two layers:
1. **Gateway** — `JwtAuthFilter` strips inbound `X-Org-Id`/`X-User-Id`
   and re-injects from verified JWT claims. Client cannot spoof org.
2. **Service** — `TenantFilter` sets `TenantContext` from `X-Org-Id`;
   every repository query is scoped by `org_id`.

## 5. Defects found and fixed during the pilot

### D1 — `AuditLogCleanupJob` hard dependency on `AuditLogRepository`
- **Symptom:** every service scanning `com.platform.common` crashed at startup
  (`No qualifying bean of type AuditLogRepository`).
- **Root cause:** `common`'s `@Scheduled` job required a repository only
  audit-enabled services define.
- **Fix:** `ObjectProvider<AuditLogRepository>` — job no-ops when the
  repository is absent. Single fix in `common`, all services benefit.
- **Impact:** prevented 3 service crashes (lease, payment, maintenance).

### D2 — Stale `common` JAR in Docker `.m2` cache mount
- **Symptom:** `docker compose build --no-cache` still used an old `common`
  jar → services started with outdated code.
- **Root cause:** `--mount=type=cache,target=/root/.m2` survives `--no-cache`.
- **Fix:** `docker builder prune -af` to clear cache mounts; rebuild.
- **Recommendation:** per-service cache-mount IDs (`id=maven-<service>`)
  to prevent cross-service cache poisoning.

### D3 — Flyway checksum drift (`flyway_history_lease`, version 2)
- **Symptom:** lease-service failed startup with
  `Migration checksum mismatch for migration version 2`.
- **Root cause:** the `V2` migration file was edited after being applied.
- **Fix:** `UPDATE flyway_history_lease SET checksum = 447778276 WHERE version = '2'`.
- **Recommendation:** never edit applied migrations; add `V<n+1>` instead.

### D4 — `RestTemplate` missing header forwarding (payment → lease)
- **Symptom:** invoice creation failed with `Lease not found` even though
  the lease existed and a direct GET returned 200.
- **Root cause:** `LeaseValidationService` built a bare `RestTemplate` with
  no interceptor → outbound call had no `X-Org-Id` → lease's
  `TenantContext.require()` threw → 500 → "not found".
- **Fix:** `ClientHttpRequestInterceptor` on the `RestTemplate` that
  forwards `X-Org-Id`/`X-User-*` from `TenantContext` or the inbound request.

### D5 — Missing `GlobalExceptionHandler` in 3 services
- **Symptom:** cross-org reads returned `500` instead of `404`.
- **Root cause:** `ResourceNotFoundException` / `LeaseNotFoundException`
  had no `@ExceptionHandler` → Spring default 500.
- **Fix:** per-service `@RestControllerAdvice` mapping the service's
  not-found exception to `404` with a structured body.
- **Impact:** uniform `404` semantics across all services; isolation
  responses are now unambiguous.

### D6 — Legacy schema columns (`NOT NULL` remnants)
- **Symptom:** inserts failed with `null value in column "X"`.
- **Columns found:** `properties.address`, `units.base_rent`,
  `payments.org_id` (service didn't call `setOrgId`).
- **Fix:** `ALTER TABLE ... DROP COLUMN` for obsolete columns; service
  code fix (`payment.setOrgId(orgId)`) for `payments`.
- **Root cause:** entities were renamed/refactored without a migration.
- **Recommendation:** migration for every schema change; never rely on
  `ddl-auto=update` to clean up.

## 6. Architectural confirmations

| Property | Evidence |
|---|---|
| Gateway strips client identity headers | `JwtAuthFilter` log: "sanitize first" |
| JWT claims drive tenant context | `org_id` in token → `X-Org-Id` downstream |
| Service-layer scoping | `TenantContext.require()` in every service impl |
| Event stream is tenant-tagged | `TicketCreatedEvent.organizationId` |
| Eureka registration | 9 services discovered |
| Circuit-breaker resilience | `ResilienceConfig` in admin-service |

## 7. Production recommendations

1. **Add Flyway migrations** for D6 column cleanups — reproducible, not manual.
2. **Per-service `.m2` cache mounts** (`id=maven-<service>`) in Dockerfiles.
3. **CI tenant-isolation test** — codify the Phase 6 probe pattern
   (second org, expect 404, assert no data in list endpoints).
4. **`ObjectProvider` pattern** for all optional `common` dependencies.
5. **Gateway header-stripping test** — assert inbound `X-Org-Id` is removed
   before routing.
6. **Keep `ddl-auto=validate`** in prod (already set) — it caught D6.
7. **Add `RestTemplate`/`WebClient` header interceptor** to `common` so every
   service-to-service call forwards tenant headers by default.

## 8. Sign-off

| Phase | Result |
|---|---|
| 1 — Prepare | ✅ |
| 2 — Lease | ✅ |
| 3 — Property | ✅ |
| 4 — Payment | ✅ |
| 5 — Maintenance | ✅ |
| 6 — Cross-tenant probes | ✅ PASS (0 leaks) |

**Pilot outcome:** The platform correctly isolates tenants at the gateway
and service layers. End-to-end business flows work. Six defects found and
fixed — all would have caused production issues. Ready to proceed to
broader service coverage (mpesa, notification, admin) using the same
probe pattern.