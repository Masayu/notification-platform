package com.appfuxion.notify.shared.tenant;

import com.appfuxion.notify.shared.security.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/tenants")
public class TenantController {

    private static final Logger log = LoggerFactory.getLogger(TenantController.class);
    private final TenantRepository tenants;

    public TenantController(TenantRepository tenants) {
        this.tenants = tenants;
    }

    public record Profile(String tenantId, String name, String timezone, int maxCampaignsPerMonth,
                          long maxMessagesPerMonth, int usedCampaigns, long usedMessages) {
    }

    @GetMapping("/me")
    public Profile me() {
        log.info("Tenant profile requested");
        TenantRecord t = tenants.find(TenantContext.current())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        return new Profile(t.id().value(), t.name(), t.timezone().getId(), t.quota().maxCampaignsPerMonth(),
                t.quota().maxMessagesPerMonth(), t.quota().usedCampaigns(), t.quota().usedMessages());
    }
}
