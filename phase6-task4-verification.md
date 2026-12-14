# Phase 6 — Task 4 Verification (async paths) — PASS

## F4a — property deserialization + ack (PASS)
- KafkaConfig: StringDeserializer + MANUAL_IMMEDIATE
- Consumers: String rawPayload + ObjectMapper
- No 'No type information', no 'No Acknowledgment'

## F1 — org scoping (PASS)
### Positive (org ...0001)
- Log: "Property 8db05451-... marked as OCCUPIED (org ...0001)"
- Log: "Unit C-301 ... marked as OCCUPIED by tenant f1f165d5-..."
- DB: properties.status=OCCUPIED, org_id=...0001
### Negative (forged org ...0002)
- Log: "Property 8db05451-... not found in org ...0002 — possible cross-org event"
- Status unchanged
### Root cause
- findByPropertyIdAndOrgId (business column) -> findByIdAndOrgId (PK)
- Lease.propertyId is the property PK, not the business property_id

## F2 — fail-closed (PASS)
- Log: "No organizationId for event LEASE_CREATED (tenant=...0086) — dropping (fail-closed)"
- Mongo: countDocuments({leaseId:'...0088'}) = 0
- No write to PLACEHOLDER_ORG or any org

## F4b — producer type headers (PASS)
- add.type.headers=false removed from property/maintenance/notification producers
- src grep: no active add.type.headers setting

## Summary
4 async defects found and fixed. End-to-end verified:
lease event -> property OCCUPIED (org ...0001) + unit OCCUPIED;
forged org ...0002 -> skipped (cross-org event, status unchanged);
no-org event -> dropped (fail-closed), 0 docs.
Zero cross-tenant writes in the async path.
