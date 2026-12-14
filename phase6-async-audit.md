# Phase 6 — Async Paths Audit (Task 4)

## Inventory

### Kafka listeners
| Service | Class | Topics | TenantContext? | Org source |
|---|---|---|---|---|
| auth | UserEventConsumer | auth.user.events | no | n/a (outbox) |
| lease | SagaReplyConsumer | lease-saga-replies | no | lease.org_id from DB |
| notification | KafkaNotificationConsumer | 13 topics | no | event.organizationId → prefs → fail-closed |
| property | LeaseCreatedConsumer | lease.lease.created | no | event.organizationId |
| property | LeaseTerminatedConsumer | lease.lease.terminated | no | event.organizationId |

### Scheduled jobs
| Service | Class | Cron | TenantContext? | Scoping |
|---|---|---|---|---|
| auth | OutboxPublisher.drainOutbox | every 5s | no | system-global |
| auth | OutboxPublisher.purgePublished | 3AM | no | system-global |
| common | AuditLogCleanupJob | 2AM | no | findDistinctOrgIds loop |
| payment | InvoiceScheduler | 1AM | no | system-global by design |

## Findings (4, all fixed)

### F1 — Property consumers: wrong column + no org scope
- Queried findByPropertyIdAndOrgId (business property_id) instead of findByIdAndOrgId (PK).
- Lease.propertyId is the property PK, not the business property_id.
- No org filter in the original code.
- Risk: cross-org property update on a forged lease event.
- Fix: findByIdAndOrgId(propertyId, orgId); skip if not found (cross-org guard).

### F2 — Notification consumer fail-open
- No-org events were written to PLACEHOLDER_ORG (...0001).
- Risk: cross-tenant data appears in org A's inbox.
- Fix: fail closed — log + ack + drop. No guessed org.

### F4a — Property deserialization (JsonDeserializer)
- KafkaConfig built ErrorHandlingDeserializer<JsonDeserializer> with
  USE_TYPE_INFO_HEADERS=false and no default type → 'No type information
  in headers and no default type provided' on every lease event.
- Also: ack-mode not set → 'No Acknowledgment available' after deserialization fixed.
- Fix: StringDeserializer + String rawPayload + ObjectMapper; MANUAL_IMMEDIATE ack.

### F4b — Producer type-header inconsistency
- add.type.headers=false in property/maintenance/notification producers.
- Any future JsonDeserializer consumer would fail on their events.
- Fix: removed from all three (Spring default restored: __TypeId__ emitted).

## Conclusion
4 async defects found and fixed. HTTP path (Tasks 1-3) was clean; the async
path had four latent bugs that only end-to-end event tracing surfaced.
