package com.appfuxion.notify.provider;

import com.appfuxion.notify.provider.ProviderSimulator.Result;
import com.appfuxion.notify.provider.ProviderSimulator.SendRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import java.util.Map;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Simulated provider API. Internal: in production this would be an external service, not part of the app. */
@RestController
@RequestMapping("/provider")
public class ProviderController {

    public record Body(@NotBlank String idempotencyKey, @NotBlank String to, String content) {
    }

    private static final Set<String> CHANNELS = Set.of("email", "sms", "push");
    private final ProviderSimulator simulator;

    public ProviderController(ProviderSimulator simulator) {
        this.simulator = simulator;
    }

    @PostMapping("/{channel}/send")
    public ResponseEntity<Map<String, String>> send(@PathVariable String channel, @Valid @RequestBody Body body) {
        if (!CHANNELS.contains(channel)) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("code", "NOT_FOUND"));
        }
        Result result = simulator.send(channel, new SendRequest(body.idempotencyKey(), body.to(), body.content()));
        return switch (result.status()) {
            case OK -> ResponseEntity.ok(Map.of("providerMessageId", result.providerMessageId()));
            case RATE_LIMITED -> ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                    .body(Map.of("code", "RATE_LIMITED"));
            case UNAVAILABLE -> ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .body(Map.of("code", "PROVIDER_UNAVAILABLE"));
        };
    }
}
