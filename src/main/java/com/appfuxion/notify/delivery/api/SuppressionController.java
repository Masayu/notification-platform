package com.appfuxion.notify.delivery.api;

import com.appfuxion.notify.shared.domain.Channel;
import com.appfuxion.notify.shared.domain.TenantId;
import com.appfuxion.notify.shared.security.TenantContext;
import com.appfuxion.notify.shared.tenant.TenantRepository;
import com.appfuxion.notify.shared.web.ApiException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Opt-out list: a tenant suppresses its own recipients; only a platform admin may suppress globally. */
@RestController
@RequestMapping("/suppressions")
public class SuppressionController {

    public record SuppressionRequest(@NotBlank @Size(max = 128) String recipientId, @NotNull Channel channel,
                                     Boolean global) {
    }

    private final JdbcTemplate jdbc;
    private final TenantRepository tenants;

    public SuppressionController(JdbcTemplate jdbc, TenantRepository tenants) {
        this.jdbc = jdbc;
        this.tenants = tenants;
    }

    @PostMapping
    public ResponseEntity<Map<String, Object>> add(@Valid @RequestBody SuppressionRequest request) {
        TenantId tenant = TenantContext.current();
        boolean global = Boolean.TRUE.equals(request.global());
        if (global && !tenants.find(tenant).orElseThrow().platformAdmin()) {
            throw new ApiException(HttpStatus.FORBIDDEN, "FORBIDDEN", "Only a platform admin can add global suppressions");
        }
        int inserted = jdbc.update("""
                insert into suppression(tenant_id, recipient_id, channel) values (?, ?, ?)
                on conflict (coalesce(tenant_id, ''), recipient_id, channel) do nothing""",
                global ? null : tenant.value(), request.recipientId(), request.channel().name());
        Map<String, Object> body = Map.of("recipientId", request.recipientId(), "channel", request.channel(),
                "global", global);
        return ResponseEntity.status(inserted == 1 ? HttpStatus.CREATED : HttpStatus.OK).body(body);
    }
}
