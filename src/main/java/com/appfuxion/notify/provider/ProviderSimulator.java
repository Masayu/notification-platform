package com.appfuxion.notify.provider;

import com.appfuxion.notify.shared.logging.Masker;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * Simulated email/SMS/push provider. "Sending" means writing a masked row to provider_log, as the
 * assessment asks for outputs to be logged to the database rather than sent anywhere.
 */
@Service
public class ProviderSimulator {

    public enum Status { OK, RATE_LIMITED, UNAVAILABLE }

    public record SendRequest(String idempotencyKey, String to, String content) {
    }

    public record Result(Status status, String providerMessageId) {
    }

    private final ProviderBehavior behavior;
    private final JdbcTemplate jdbc;
    private final Clock clock;

    public ProviderSimulator(ProviderBehavior behavior, JdbcTemplate jdbc, Clock clock) {
        this.behavior = behavior;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    public Result send(String channel, SendRequest request) {
        if (!behavior.tryAcquire(channel, clock.millis())) {
            return new Result(Status.RATE_LIMITED, null);
        }
        String existing = findExisting(request.idempotencyKey());
        if (existing != null) {
            return new Result(Status.OK, existing);
        }
        behavior.simulateLatency();
        if (behavior.shouldFail()) {
            return new Result(Status.UNAVAILABLE, null);
        }
        jdbc.update("""
                insert into provider_log(idempotency_key, channel, masked_to, provider_message_id)
                values (?, ?, ?, ?) on conflict (idempotency_key) do nothing""",
                request.idempotencyKey(), channel, Masker.maskAny(request.to()), "pm-" + UUID.randomUUID());
        return new Result(Status.OK, findExisting(request.idempotencyKey()));
    }

    private String findExisting(String key) {
        List<String> ids = jdbc.queryForList(
                "select provider_message_id from provider_log where idempotency_key = ?", String.class, key);
        return ids.isEmpty() ? null : ids.get(0);
    }
}
