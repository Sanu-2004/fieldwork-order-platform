package dev.orderflow.order;

import dev.orderflow.common.http.ApiException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

@Component
class InventoryClient {
    private final RestClient rest;

    InventoryClient(RestClient.Builder builder, @Value("${app.inventory-url}") String url) {
        var http = java.net.http.HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
        var requests = new JdkClientHttpRequestFactory(http);
        requests.setReadTimeout(Duration.ofSeconds(3));
        this.rest = builder.baseUrl(url).requestFactory(requests).build();
    }

    Map<UUID, Quote> quote(List<UUID> ids, String token) {
        try {
            List<Quote> quotes = rest.post().uri("/internal/catalog/quote")
                    .headers(headers -> headers.setBearerAuth(token))
                    .body(Map.of("productIds", ids)).retrieve()
                    .body(new ParameterizedTypeReference<List<Quote>>() {});
            if (quotes == null) {
                throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "The catalog returned no quote.");
            }
            return quotes.stream().collect(Collectors.toMap(Quote::id, Function.identity()));
        } catch (RestClientException exception) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "The catalog is temporarily unavailable.");
        }
    }

    record Quote(UUID id, String name, long unitPriceCents, long available) {}
}
