package dev.orderflow.payment;

import dev.orderflow.common.http.ApiException;
import java.time.Duration;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

@Component
class PayableOrders {
    private final RestClient rest;

    PayableOrders(RestClient.Builder builder, @Value("${app.order-url}") String url) {
        var http = java.net.http.HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
        var requests = new JdkClientHttpRequestFactory(http);
        requests.setReadTimeout(Duration.ofSeconds(3));
        this.rest = builder.baseUrl(url).requestFactory(requests).build();
    }

    OrderSnapshot get(UUID orderId, String accessToken) {
        try {
            OrderSnapshot order = rest.get().uri("/api/orders/{id}", orderId)
                    .headers(headers -> headers.setBearerAuth(accessToken))
                    .retrieve().body(OrderSnapshot.class);
            if (order == null) {
                throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "The order service returned no order.");
            }
            return order;
        } catch (RestClientResponseException exception) {
            if (exception.getStatusCode() == HttpStatus.NOT_FOUND) {
                throw new ApiException(HttpStatus.NOT_FOUND, "Order not found.");
            }
            throw unavailable();
        } catch (RestClientException exception) {
            throw unavailable();
        }
    }

    private static ApiException unavailable() {
        return new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "The order service is temporarily unavailable.");
    }

    record OrderSnapshot(String status, long totalCents, String currency) {}
}
