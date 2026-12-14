package com.platform.common.audit;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

@Component
@RequiredArgsConstructor
@Slf4j
public class AuditLogCleanupJob {

    private final ObjectProvider<AuditLogRepository> auditLogRepositoryProvider;
    private final TenantRetentionPolicy retentionPolicy;

    /**
     * Runs nightly at 2 AM. Deletes audit logs older than the
     * per-tenant retention period.
     * <p>
     * No-op if this service does not provide an {@link AuditLogRepository}
     * (i.e. it has no audit table). This allows {@code common} to be scanned
     * by every service without requiring each one to define the repository.
     */
    @Scheduled(cron = "0 0 2 * * *")
    @Transactional
    public void cleanupExpiredAuditLogs() {
        AuditLogRepository auditLogRepository = auditLogRepositoryProvider.getIfAvailable();
        if (auditLogRepository == null) {
            log.debug("AuditLogRepository not present in this service — skipping audit cleanup");
            return;
        }

        log.info("Starting audit log cleanup");

        List<UUID> orgIds = auditLogRepository.findDistinctOrgIds();
        int totalDeleted = 0;

        for (UUID orgId : orgIds) {
            LocalDateTime cutoff = retentionPolicy.getCutoff(orgId);
            int deleted = auditLogRepository.deleteOldByOrg(orgId, cutoff);
            totalDeleted += deleted;
            log.info("Deleted {} audit logs for org {} (cutoff {})", deleted, orgId, cutoff);
        }

        log.info("Audit log cleanup complete: {} total deleted across {} orgs",
                totalDeleted, orgIds.size());
    }
}