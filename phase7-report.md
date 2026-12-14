
---

 `phase7-report.md`

```markdown
# Pilot Report — Tenant/Landlord SaaS Platform
**Date:** 2026-12-14
**Scope:** 8 services + gateway + async paths
**Test:** Multi-tenant isolation (HTTP + async) + end-to-end business flows
**Result:** PASS — 0 cross-tenant leaks, 0 cross-tenant writes, 10 defects fixed

## 1. Executive summary

The pilot exercised the full tenant lifecycle through the API gateway
(property → unit → lease → invoice → payment → maintenance ticket), then
extended to true cross-org probes, multi-org mixing, gateway load, and
asynchronous event paths.

**10 defects** were found and fixed during the pilot — 6 in the HTTP path,
4 in the async path. Every defect would have caused a production incident
(silent 500s, cross-tenant write risk, cache poisoning, event loss).

**Isolation holds** at both the synchronous and asynchronous layers:
- HTTP: 0 cross-tenant leaks across 4 resources × 3 attack vectors
- Async: 0 cross-tenant writes; forged-org events skipped; no-org events dropped

## 2. Environment

| Component | Version / Image | Status |
|---|---|---|
| Spring Boot | 3.3.4 | — |
| PostgreSQL | 15.19 | healthy |
| MongoDB | 7.0 | healthy |
| Kafka | 3.8.0 | healthy |
| Redis | 7 | healthy |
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
- 3 properties, 6 units created via the gateway
- Verified: `SELECT p.name, u.unit_number FROM units u JOIN properties p ON p.id = u.property_id`

### 3.2 Lease (Phase 2)
- `POST /api/v1/leases` → 201, `DRAFT` → approve → `ACTIVE`
- id `54c0df74-9d6d-4cd6-b498-7b8fe4595635`, property `599a805c-...`, tenant `f1f165d5-...`, landlord `c1d57dfa-...`
- DB verified: `SELECT ... FROM leases` shows ACTIVE

### 3.3 Payment (Phase 4)
- `POST /api/v1/invoices` → 201 (`INV-2026-12-001-A`, 45000)
- `POST /api/v1/payments` → 201 (`digital_wallet`, 45000)
- `PATCH .../process?status=success` → 200; `PATCH .../apply` → 204
- Invoice re-fetched: `status: paid`, `paidAmount: 45000`
- DB verified

### 3.4 Maintenance (Phase 5)
- `POST /api/v1/tickets` → 201, `OPEN`
- `PATCH .../status?status=resolved` → 200, `RESOLVED`
- Kafka `TicketResolvedEvent` published (with `organizationId`)
- DB verified

## 4. Cross-tenant isolation

### 4.1 Cross-org reads via gateway (Phase 6)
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

### 4.3 Direct-to-service with forged `X-Org-Id: ...0002`
All `404` — service-layer `TenantContext` scopes correctly.

### 4.4 Negative control
Expired token → `401` (gateway rejects before routing).

### 4.5 True cross-org auth/notification (Task 1)
- Org B token, org A notification: GET → `200` empty; WRITE → `404`; direct+forged → `404`
- Isolation is **org-level AND recipient-level** (both filters in every query)
- Negative controls: expired `401`, malformed publicId `400`

### 4.6 Multi-org mixing (Task 2)
- Scenario A (B→A): `404` × 4
- Scenario B (A→B): `404`
- Scenario C (interleaved A,B,A,B): each token sees only its own org data — **no state bleed**

### 4.7 Gateway under load (Task 3)
- 50 VUs, 60s, alternating org A/B
- **8146 checks, 0 failed, 0 leaks**
- Forged `X-Org-Id` stripped; cross-org reads `404`
- `http_req_failed: 49.5%` is by design (2 of 4 requests assert `404`)

### 4.8 Async paths (Task 4) — 4 defects found and fixed

| # | Defect | Fix |
|---|---|---|
| F1 | Property consumers queried the wrong column (`property_id` vs PK `id`) and lacked org scope | `findByIdAndOrgId` + org from event + skip on mismatch |
| F2 | Notification consumer wrote no-org events to PLACEHOLDER_ORG `...0001` | Fail closed — drop, 0 docs |
| F4a | Property consumer's `JsonDeserializer` failed (type-header coupling) + ack-mode missing | String + ObjectMapper + `MANUAL_IMMEDIATE` |
| F4b | 3 producers disabled type headers | Removed (`add.type.headers: false`) |

**Verified end-to-end:**
- lease event → property `OCCUPIED (org ...0001)` + unit `OCCUPIED`
- forged org `...0002` → `cross-org event` skipped (status unchanged)
- no-org event → fail-closed (dropped, 0 Mongo docs)

**Zero cross-tenant writes in the async path.**

### 4.9 Conclusion
Zero cross-tenant data leaks. Isolation enforced at two layers:
1. **Gateway** — `JwtAuthFilter` strips inbound `X-Org-Id`/`X-User-Id` and re-injects from verified JWT claims. Client cannot spoof org.
2. **Service** — `TenantFilter` sets `TenantContext` from `X-Org-Id`; every repository query is scoped by `org_id`. Async consumers derive org from the event payload.

## 5. Defects found and fixed

### D1 — `AuditLogCleanupJob` hard dependency on `AuditLogRepository`
- **Symptom:** every service scanning `com.platform.common` crashed at startup.
- **Fix:** `ObjectProvider<AuditLogRepository>` — job no-ops when the repository is absent.
- **Impact:** prevented 3 service crashes (lease, payment, maintenance).

### D2 — Stale `common` JAR in Docker `.m2` cache mount
- **Symptom:** `--no-cache` still used an old `common` jar.
- **Fix:** `docker builder prune -af`; recommend per-service cache-mount IDs.

### D3 — Flyway checksum drift (`flyway_history_lease`, version 2)
- **Symptom:** lease-service failed startup with checksum mismatch.
- **Fix:** updated the recorded checksum. Recommend: never edit applied migrations.

### D4 — `RestTemplate` missing header forwarding (payment → lease)
- **Symptom:** invoice creation failed with "Lease not found" (500 from lease).
- **Fix:** `ClientHttpRequestInterceptor` forwards `X-Org-Id`/`X-User-*`.

### D5 — Missing `GlobalExceptionHandler` in 3 services
- **Symptom:** cross-org reads returned `500` instead of `404`.
- **Fix:** per-service `@RestControllerAdvice` maps not-found to `404`.

### D6 — Legacy schema columns (`NOT NULL` remnants)
- **Columns:** `properties.address`, `units.base_rent`, `payments.org_id` (unset).
- **Fix:** `DROP COLUMN`/`DROP NOT NULL`; service code fix (`payment.setOrgId`).

### D7 — Async path isolation defects (F1–F4b)
- 4 latent bugs surfaced only by end-to-end event tracing. All fixed and verified.
- See §4.8.

## 6. Architectural confirmations

| Property | Evidence |
|---|---|
| Gateway strips client identity headers | `JwtAuthFilter` sanitizes first |
| JWT claims drive tenant context | `org_id` in token → `X-Org-Id` downstream |
| Service-layer scoping | `TenantContext.require()` in every service impl |
| Async org from event payload | `event.getOrganizationId()` in consumers |
| Event stream is tenant-tagged | `TicketCreatedEvent.organizationId` |
| Eureka registration | 9 services discovered |
| Circuit-breaker resilience | `ResilienceConfig` in admin-service |

## 7. Production recommendations

1. **Add Flyway migrations** for D6 column cleanups — reproducible, not manual.
2. **Per-service `.m2` cache mounts** (`id=maven-<service>`) in Dockerfiles.
3. **CI tenant-isolation test** — codify the Phase 6 / Task 1–4 probe patterns.
4. **`ObjectProvider` pattern** for all optional `common` dependencies.
5. **Gateway header-stripping test** — assert inbound `X-Org-Id` is removed.
6. **Keep `ddl-auto=validate`** in prod — it caught D6.
7. **`RestTemplate`/`WebClient` header interceptor** in `common` for service-to-service calls.
8. **String + ObjectMapper** for Kafka consumers that carry known event types — avoids type-header coupling (F4a).
9. **Fail-closed** for async consumers with no resolvable org (F2).

## 8. Sign-off

| Phase / Task | Result |
|---|---|
| 1 — Prepare | ✅ |
| 2 — Lease | ✅ |
| 3 — Property | ✅ |
| 4 — Payment | ✅ |
| 5 — Maintenance | ✅ |
| 6 — Cross-tenant probes | ✅ PASS (0 leaks) |
| Task 1 — True cross-org auth/notification | ✅ PASS |
| Task 2 — Multi-org mixing | ✅ PASS |
| Task 3 — Gateway under load | ✅ PASS (8146 checks, 0 leaks) |
| Task 4 — Async paths | ✅ PASS (4 defects fixed) |
| Task 5 — Cloud deployment | ⏳ Deferred (ops follow-up) |

**Pilot outcome:** The platform correctly isolates tenants at the gateway and
service layers, in both synchronous and asynchronous paths. End-to-end business
flows work. **10 defects found and fixed** — 6 HTTP, 4 async. Ready to proceed
to broader coverage (mpesa, notification, admin) and a wider rollout.