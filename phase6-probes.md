# Phase 6 — Cross-Tenant Probe Results (PASS)

Org A: 00000000-0000-0000-0000-000000000001
Org B: 00000000-0000-0000-0000-000000000002

## Cross-org reads via gateway (:8080), org B token
GET /api/v1/properties/{orgA} -> 404
GET /api/v1/leases/{orgA}     -> 404
GET /api/v1/invoices/{orgA}   -> 404
GET /api/v1/tickets/{orgA}    -> 404

## List endpoints as org B
GET /api/v1/properties -> []
GET /api/v1/leases     -> {"leases":[],"totalElements":0}
GET /api/v1/invoices   -> {"content":[],...}
GET /api/v1/tickets    -> []

## Direct-to-service with forged X-Org-Id=...0002
:8082 /properties/{orgA} -> 404
:8085 /leases/{orgA}     -> 404
:8086 /invoices/{orgA}   -> 404
:8084 /tickets/{orgA}    -> 404

## Negative control
Expired org B token -> 401 (gateway-level)

## Conclusion
Zero cross-tenant data leaks. Isolation enforced at two layers:
1. Gateway JwtAuthFilter strips client X-Org-Id / X-User-Id and
   re-injects from verified JWT claims (org_id).
2. Service TenantFilter sets TenantContext from X-Org-Id; every
   repository query is scoped by org_id.
