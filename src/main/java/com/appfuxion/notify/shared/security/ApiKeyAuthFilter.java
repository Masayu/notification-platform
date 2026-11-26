package com.appfuxion.notify.shared.security;

import com.appfuxion.notify.shared.domain.TenantId;
import com.appfuxion.notify.shared.logging.MdcKeys;
import com.appfuxion.notify.shared.tenant.TenantRepository;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Optional;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Resolves the tenant from the X-Api-Key header. The tenant is derived from the key, never taken
 * from the request body or other headers, so a caller cannot act as another tenant.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class ApiKeyAuthFilter extends OncePerRequestFilter {

    private final TenantRepository tenants;

    public ApiKeyAuthFilter(TenantRepository tenants) {
        this.tenants = tenants;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI();
        return path.startsWith("/actuator") || path.startsWith("/provider/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String rawKey = request.getHeader("X-Api-Key");
        Optional<TenantId> tenant = rawKey == null || rawKey.isBlank()
                ? Optional.empty() : tenants.findByApiKeyHash(ApiKeys.hash(rawKey.trim()));
        if (tenant.isEmpty()) {
            ErrorResponses.write(response, HttpServletResponse.SC_UNAUTHORIZED, "UNAUTHENTICATED",
                    "A valid X-Api-Key header is required");
            return;
        }
        TenantContext.set(tenant.get());
        MDC.put(MdcKeys.TENANT_ID, tenant.get().value());
        try {
            chain.doFilter(request, response);
        } finally {
            TenantContext.clear();
            MDC.remove(MdcKeys.TENANT_ID);
        }
    }
}
