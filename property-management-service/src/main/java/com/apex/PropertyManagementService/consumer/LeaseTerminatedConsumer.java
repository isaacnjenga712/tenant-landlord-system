package com.apex.PropertyManagementService.consumer;

import com.apex.PropertyManagementService.entity.Unit;
import com.apex.PropertyManagementService.entity.enums.PropertyStatus;
import com.apex.PropertyManagementService.entity.enums.UnitStatus;
import com.apex.PropertyManagementService.repository.PropertyRepository;
import com.apex.PropertyManagementService.repository.UnitRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.platform.common.constants.KafkaTopics;
import com.platform.common.events.lease.LeaseTerminatedEvent;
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
public class LeaseTerminatedConsumer {

    private final PropertyRepository propertyRepository;
    private final UnitRepository unitRepository;
    private final ObjectMapper objectMapper;

    @KafkaListener(topics = KafkaTopics.LEASE_TERMINATED, groupId = "property-group")
    public void handleLeaseTerminated(String rawPayload, Acknowledgment ack) {
        LeaseTerminatedEvent event;
        try {
            event = objectMapper.readValue(rawPayload, LeaseTerminatedEvent.class);
        } catch (Exception e) {
            log.error("Failed to deserialize LeaseTerminatedEvent: {}", e.getMessage(), e);
            ack.acknowledge();
            return;
        }

        UUID propertyId = event.getPropertyId();
        UUID orgId = event.getOrganizationId();

        if (orgId == null) {
            log.warn("LeaseTerminatedEvent for property {} has no organizationId — skipping", propertyId);
            ack.acknowledge();
            return;
        }

        log.info("Lease terminated for property: {}, tenant: {}, reason: {}, org: {}",
                propertyId, event.getTenantId(), event.getReason(), orgId);

        try {
            // Revert property status to AVAILABLE — org-scoped, by PK (id)
            propertyRepository.findByIdAndOrgId(propertyId, orgId)
                    .ifPresentOrElse(
                            property -> {
                                property.setStatus(PropertyStatus.AVAILABLE);
                                propertyRepository.save(property);
                                log.info("Property {} marked as AVAILABLE (org {})", propertyId, orgId);
                            },
                            () -> log.warn("Property {} not found in org {} — possible cross-org event",
                                    propertyId, orgId)
                    );

            // Revert units — org-scoped (unit.property_id is the property PK)
            List<Unit> units = unitRepository.findByOrgIdAndPropertyId(orgId, propertyId);
            if (!units.isEmpty()) {
                Unit unit = units.get(0);
                unit.setStatus(UnitStatus.AVAILABLE);
                unit.setCurrentTenantId(null);
                unitRepository.save(unit);
                log.info("Unit {} (property {}, org {}) marked as AVAILABLE",
                        unit.getUnitNumber(), propertyId, orgId);
            } else {
                log.debug("No units found for propertyId: {} org: {}", propertyId, orgId);
            }

            ack.acknowledge();
        } catch (Exception e) {
            log.error("Error processing LeaseTerminatedEvent: {}", e.getMessage(), e);
            ack.acknowledge();
        }
    }
}