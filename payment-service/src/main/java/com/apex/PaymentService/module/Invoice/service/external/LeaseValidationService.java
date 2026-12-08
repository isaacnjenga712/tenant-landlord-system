package com.apex.PaymentService.module.Invoice.service.external;

import com.platform.common.tenant.TenantContext;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.http.HttpRequest;
import org.springframework.http.client.ClientHttpRequestExecution;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.io.IOException;
import java.util.Map;
import java.util.UUID;

/**
 * Calls lease-service over HTTP to resolve tenant + landlord for a lease.
 */
@Component
@Slf4j
public class LeaseValidationService {

    private final RestTemplate restTemplate;
    private final String leaseServiceUrl;

    public LeaseValidationService(RestTemplateBuilder builder,
                                  @Value("${services.lease.url:http://lease-service:8081}") String leaseServiceUrl) {
        this.restTemplate = builder
                .additionalInterceptors(tenantHeaderInterceptor())
                .build();
        this.leaseServiceUrl = leaseServiceUrl;
    }

    /** Forwards X-Org-Id / X-User-* on every outbound call. */
    private ClientHttpRequestInterceptor tenantHeaderInterceptor() {
        return (HttpRequest request, byte[] body, ClientHttpRequestExecution execution)
                -> {
            // 1) From TenantContext (set by TenantFilter on the incoming request)
            var org = TenantContext.get();
            if (org != null) {
                request.getHeaders().set("X-Org-Id", org.toString());
            }

            // 2) Fallback to the original incoming request headers
            var attrs = (ServletRequestAttributes) RequestContextHolder.getRequestAttributes();
            if (attrs != null) {
                HttpServletRequest req = attrs.getRequest();
                copyIfAbsent(request, req, "X-Org-Id");
                copyIfAbsent(request, req, "X-User-Id");
                copyIfAbsent(request, req, "X-User-Role");
            }
            return execution.execute(request, body);
        };
    }

    private void copyIfAbsent(HttpRequest target, HttpServletRequest source, String name) {
        if (target.getHeaders().containsKey(name)) return;
        String v = source.getHeader(name);
        if (v != null && !v.isBlank()) target.getHeaders().set(name, v);
    }

    public record LeaseInfo(UUID tenantId, UUID landlordId, UUID propertyId) {}

    public boolean exists(UUID leaseId) {
        try {
            getLease(leaseId);
            return true;
        } catch (Exception e) {
            log.warn("Lease {} lookup failed: {}", leaseId, e.getMessage());
            return false;
        }
    }

    @SuppressWarnings("unchecked")
    public LeaseInfo getLease(UUID leaseId) {
        String url = leaseServiceUrl + "/api/v1/leases/" + leaseId;
        log.debug("Fetching lease from {}", url);

        Map<String, Object> body = restTemplate.getForObject(url, Map.class);
        if (body == null) {
            throw new IllegalStateException("Empty response for lease " + leaseId);
        }

        UUID tenantId = parseUuid(body.get("tenantId"));
        UUID landlordId = parseUuid(body.get("landlordId"));
        UUID propertyId = parseUuid(body.get("propertyId"));

        return new LeaseInfo(tenantId, landlordId, propertyId);
    }

    private UUID parseUuid(Object v) {
        if (v == null) return null;
        try {
            return UUID.fromString(v.toString());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}