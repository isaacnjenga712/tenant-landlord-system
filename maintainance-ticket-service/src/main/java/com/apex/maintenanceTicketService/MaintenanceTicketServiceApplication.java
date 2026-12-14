package com.apex.maintenanceTicketService;

import com.platform.common.audit.AuditLogCleanupJob;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.cloud.client.discovery.EnableDiscoveryClient;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.FilterType;
// ... other imports your class already has (e.g. @EnableDiscoveryClient, @EnableKafka, etc.)
import org.springframework.kafka.annotation.EnableKafka;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@ComponentScan(
        basePackages = {"com.apex.maintenanceTicketService", "com.platform.common"},
        excludeFilters = @ComponentScan.Filter(
                type = FilterType.ASSIGNABLE_TYPE,
                classes = AuditLogCleanupJob.class
        )
)
@EnableDiscoveryClient
@EnableKafka
@EnableAsync
@EnableScheduling
public class MaintenanceTicketServiceApplication {
    public static void main(String[] args) {
        SpringApplication.run(MaintenanceTicketServiceApplication.class, args);
    }
}