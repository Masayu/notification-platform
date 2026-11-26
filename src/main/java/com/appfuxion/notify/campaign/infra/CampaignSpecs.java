package com.appfuxion.notify.campaign.infra;

import com.appfuxion.notify.campaign.domain.Campaign;
import com.appfuxion.notify.campaign.domain.CampaignStatus;
import com.appfuxion.notify.shared.domain.Channel;
import java.util.ArrayList;
import java.util.List;
import org.springframework.data.jpa.domain.Specification;

public final class CampaignSpecs {
    private CampaignSpecs() {
    }

    public static Specification<Campaign> search(String tenantId, CampaignStatus status, Channel channel, String q) {
        return (root, query, cb) -> {
            List<jakarta.persistence.criteria.Predicate> p = new ArrayList<>();
            p.add(cb.equal(root.get("tenantId"), tenantId));
            if (status != null) {
                p.add(cb.equal(root.get("status"), status));
            }
            if (channel != null) {
                p.add(cb.equal(root.get("channel"), channel));
            }
            if (q != null && !q.isBlank()) {
                String pattern = "%" + q.trim().toLowerCase().replace("%", "\\%").replace("_", "\\_") + "%";
                var byName = cb.like(cb.lower(root.get("name")), pattern, '\\');
                try {
                    p.add(cb.or(byName, cb.equal(root.get("id"), java.util.UUID.fromString(q.trim()))));
                } catch (IllegalArgumentException notAnId) {
                    p.add(byName);
                }
            }
            return cb.and(p.toArray(new jakarta.persistence.criteria.Predicate[0]));
        };
    }
}
