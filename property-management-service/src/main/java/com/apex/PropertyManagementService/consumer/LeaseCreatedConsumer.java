package com.apex.PropertyManagementService.consumer;

import com.apex.PropertyManagementService.entity.Unit;
import com.apex.PropertyManagementService.entity.enums.PropertyStatus;
import com.apex.PropertyManagementService.entity.enums.UnitStatus;
import com.apex.PropertyManagementService.repository.PropertyRepository;
import com.apex.PropertyManagementService.repository.UnitRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.platform.common.constants.KafkaTopics;
import com.platform.common.events.lease.LeaseCreatedEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.Acknowledgment;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Slf4j
public class LeaseCreatedConsumer {

    private final PropertyRepository propertyRepository;
    private final UnitRepository unitRepository;
    private final ObjectMapper objectMapper;

    @KafkaListener(topics = KafkaTopics.LEASE_CREATED, groupId = "property-group")
    public void handleLeaseCreated(String rawPayload, Acknowledgment ack) {
        LeaseCreatedEvent event;
        try {
            event = objectMapper.readValue(rawPayload, LeaseCreatedEvent.class);
        } catch (Exception e) {
            log.error("Failed to deserialize LeaseCreatedEvent: {}", e.getMessage(), e);
            ack.acknowledge();
            return;
        }

        UUID propertyId = event.getPropertyId();
        UUID orgId = event.getOrganizationId();

        if (orgId == null) {
            log.warn("LeaseCreatedEvent for property {} has no organizationId — skipping", propertyId);
            ack.acknowledge();
            return;
        }

        log.info("Lease created for property: {}, tenant: {}, org: {}",
                propertyId, event.getTenantId(), orgId);

        try {
            UUID tenantId = event.getTenantId();

            // Update property status — org-scoped, by PK (id)
            propertyRepository.findByIdAndOrgId(propertyId, orgId)
                    .ifPresentOrElse(
                            property -> {
                                property.setStatus(PropertyStatus.OCCUPIED);
                                propertyRepository.save(property);
                                log.info("Property {} marked as OCCUPIED (org {})", propertyId, orgId);
                            },
                            () -> log.warn("Property {} not found in org {} — possible cross-org event",
                                    propertyId, orgId)
                    );

            // Update units — org-scoped (unit.property_id is the property PK)
            List<Unit> units = unitRepository.findByOrgIdAndPropertyId(orgId, propertyId);
            if (!units.isEmpty()) {
                Unit unit = units.get(0);
                unit.setStatus(UnitStatus.OCCUPIED);
                unit.setCurrentTenantId(tenantId != null ? tenantId.toString() : null);
                unitRepository.save(unit);
                log.info("Unit {} (property {}, org {}) marked as OCCUPIED by tenant {}",
                        unit.getUnitNumber(), propertyId, orgId, tenantId);
            } else {
                log.debug("No units found for propertyId: {} org: {}", propertyId, orgId);
            }

            ack.acknowledge();
        } catch (Exception e) {
            log.error("Error processing LeaseCreatedEvent: {}", e.getMessage(), e);
            ack.acknowledge();
        }
    }
}