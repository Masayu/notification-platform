package com.appfuxion.notify.delivery.provider;

import com.appfuxion.notify.shared.domain.Channel;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.env.Environment;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/** Calls the provider API over HTTP (the simulator by default; a real provider in production). */
@Component
@ConditionalOnProperty(name = "notify.provider.mode", havingValue = "http", matchIfMissing = true)
public class HttpProviderClient implements ProviderClient {

    private final Environment environment;
    private volatile RestClient client;

    public HttpProviderClient(Environment environment) {
        this.environment = environment;
    }

    /** Built on first use: in tests the server port is only known once the web server has started. */
    private RestClient client() {
        RestClient c = client;
        if (c == null) {
            String baseUrl = environment.getProperty("notify.provider.base-url",
                    "http://localhost:" + environment.getProperty("server.port", "8080"));
            c = RestClient.builder().baseUrl(baseUrl).build();
            client = c;
        }
        return c;
    }

    @Override
    public ProviderResult send(Channel channel, String idempotencyKey, String to, String content) {
        try {
            return client().post().uri("/provider/{channel}/send", channel.name().toLowerCase())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("idempotencyKey", idempotencyKey, "to", to, "content", content == null ? "" : content))
                    .exchange((request, response) -> {
                        int status = response.getStatusCode().value();
                        if (status == 200) {
                            JsonNode body = new com.fasterxml.jackson.databind.ObjectMapper()
                                    .readTree(response.getBody());
                            return ProviderResult.success(body.get("providerMessageId").asText());
                        }
                        if (status == 429) {
                            return ProviderResult.rateLimited();
                        }
                        return ProviderResult.failure("HTTP_" + status);
                    });
        } catch (RuntimeException e) {
            return ProviderResult.failure("IO_ERROR");
        }
    }
}
