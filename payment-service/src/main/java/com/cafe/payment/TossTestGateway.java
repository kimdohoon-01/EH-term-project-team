package com.cafe.payment;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;
import java.util.Set;

@Component
class TossTestGateway {
    private static final Set<String> DEFINITIVE_DECLINES = Set.of(
            "INVALID_REJECT_CARD", "REJECT_CARD_PAYMENT", "REJECT_CARD_COMPANY",
            "REJECT_ACCOUNT_PAYMENT", "PAY_PROCESS_ABORTED", "PAY_PROCESS_CANCELED",
            "NOT_FOUND_PAYMENT_SESSION");
    private final RestClient client;

    @Autowired
    TossTestGateway(@Value("${app.toss-secret-key:}") String secretKey) {
        this(secretKey.matches("test_sk_[A-Za-z0-9_-]+") ? testClient(secretKey) : null);
    }

    TossTestGateway(RestClient client) {
        this.client = client;
    }

    boolean isEnabled() {
        return client != null;
    }

    ResultStatus confirm(ConfirmRequest request) {
        boolean definitivelyDeclined = false;
        try {
            ProviderPayment approved = client.post().uri("/v1/payments/confirm")
                    .header("Idempotency-Key", "orderandgo-toss-confirm-" + request.orderId())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(request)
                    .retrieve().body(ProviderPayment.class);
            ResultStatus status = checkedStatus(request, approved);
            if (status != ResultStatus.PENDING) return status;
        } catch (RestClientResponseException error) {
            definitivelyDeclined = isDefinitiveDecline(error);
        } catch (RestClientException ignored) {
            // A lost response can mean the provider already processed the approval.
        }

        try {
            ProviderPayment payment = client.get().uri("/v1/payments/{key}", request.paymentKey())
                    .retrieve().body(ProviderPayment.class);
            if (payment != null) return checkedStatus(request, payment);
        } catch (RestClientException ignored) {
            // Without a trustworthy terminal result, leave the order pending for retry.
        }
        return definitivelyDeclined ? ResultStatus.DECLINED : ResultStatus.PENDING;
    }

    private static ResultStatus checkedStatus(ConfirmRequest request, ProviderPayment payment) {
        if (payment == null || !request.paymentKey().equals(payment.paymentKey())
                || !request.orderId().equals(payment.orderId()) || !"KRW".equals(payment.currency())
                || request.amount() != payment.totalAmount() || payment.status() == null) {
            return ResultStatus.PENDING;
        }
        return switch (payment.status()) {
            case "DONE" -> ResultStatus.APPROVED;
            case "ABORTED", "EXPIRED", "CANCELED" -> ResultStatus.DECLINED;
            default -> ResultStatus.PENDING;
        };
    }

    private static boolean isDefinitiveDecline(RestClientResponseException error) {
        if (!error.getStatusCode().is4xxClientError()) return false;
        try {
            ProviderError body = error.getResponseBodyAs(ProviderError.class);
            return body != null && body.code() != null && DEFINITIVE_DECLINES.contains(body.code());
        } catch (RestClientException | IllegalStateException ignored) {
            return false;
        }
    }

    private static RestClient testClient(String secretKey) {
        var requests = new JdkClientHttpRequestFactory(HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(2)).build());
        requests.setReadTimeout(Duration.ofSeconds(2));
        return RestClient.builder().baseUrl("https://api.tosspayments.com")
                .requestFactory(requests)
                .defaultHeaders(headers -> {
                    headers.setBasicAuth(secretKey, "");
                    headers.setAccept(List.of(MediaType.APPLICATION_JSON));
                }).build();
    }

    record ConfirmRequest(String orderId, long amount, String paymentKey) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record ProviderPayment(String orderId, long totalAmount, String paymentKey, String currency, String status) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record ProviderError(String code) {}

    enum ResultStatus { APPROVED, DECLINED, PENDING }
}
