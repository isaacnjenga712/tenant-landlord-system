# Phase 6 — Multi-Org User Mixing (Task 2) — PASS

Org A: 00000000-0000-0000-0000-000000000001 (org1new@example.com)
Org B: 00000000-0000-0000-0000-000000000002 (landlord-b@test.com)
Org B property: 3a26c757-050d-428c-8989-3adf63724c5a

## Scenario A — org B token vs org A resources (via gateway :8080)
- B->A property -> 404
- B->A lease    -> 404
- B->A invoice  -> 404
- B->A ticket   -> 404

## Scenario B — org A token vs org B resources (via gateway :8080)
- A->B property -> 404

## Scenario C — interleaved tokens (A, B, A, B)
- A token -> seesOrgA=True  seesOrgB=False
- B token -> seesOrgA=False seesOrgB=True
- A token -> seesOrgA=True  seesOrgB=False
- B token -> seesOrgA=False seesOrgB=True

## Conclusion
Bidirectional isolation holds, and no state bleeds across interleaved
tokens within the same session. TenantContext is set per-request from
the gateway-injected X-Org-Id and cleared in a finally block, so
alternating tokens cannot leak org A's data into org B's view or
vice versa.
