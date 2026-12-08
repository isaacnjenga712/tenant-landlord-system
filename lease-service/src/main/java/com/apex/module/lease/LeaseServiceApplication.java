package com.apex.module.lease;

import com.platform.common.audit.AuditLogCleanupJob;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.FilterType;
import org.springframework.data.jpa.repository.config.EnableJpaAuditing;
import org.springframework.transaction.annotation.EnableTransactionManagement;

@SpringBootApplication
@ComponentScan(
        basePackages = {"com.apex.module.lease", "com.platform.common"},
        excludeFilters = @ComponentScan.Filter(
                type = FilterType.ASSIGNABLE_TYPE,
                classes = AuditLogCleanupJob.class
        )
)
@EnableTransactionManagement
@EnableJpaAuditing
public class LeaseServiceApplication {
    public static void main(String[] args) {
        SpringApplication.run(LeaseServiceApplication.class, args);
    }
}