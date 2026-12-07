package com.cafe.payment;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.ExpectedCount;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import static com.cafe.payment.TossTestGateway.ResultStatus.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

class TossTestGatewayTest {
    private static final String FIXTURE_BASE = "https://toss-fixture.invalid";
    private static final String CONFIRM_URI = FIXTURE_BASE + "/v1/payments/confirm";
    private static final String LOOKUP_URI = FIXTURE_BASE + "/v1/payments/fixture-key";
    private static final String DONE = """
            {"orderId":"fixture-order","totalAmount":6500,"paymentKey":"fixture-key",
            "currency":"KRW","status":"DONE","method":"카드"}
            """;
    private final TossTestGateway.ConfirmRequest order =
            new TossTestGateway.ConfirmRequest("fixture-order", 6500, "fixture-key");
    private MockRestServiceServer provider;
    private TossTestGateway gateway;

    @BeforeEach
    void setup() {
        var client = RestClient.builder().baseUrl(FIXTURE_BASE);
        provider = MockRestServiceServer.bindTo(client).build();
        gateway = new TossTestGateway(client.build());
    }

    @Test
    void confirmsExactOrderAndReusesStableIdempotencyKey() {
        provider.expect(ExpectedCount.twice(), requestTo(CONFIRM_URI))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("Idempotency-Key", "orderandgo-toss-confirm-fixture-order"))
                .andExpect(jsonPath("$.orderId").value("fixture-order"))
                .andExpect(jsonPath("$.amount").value(6500))
                .andExpect(jsonPath("$.paymentKey").value("fixture-key"))
                .andRespond(withSuccess(DONE, MediaType.APPLICATION_JSON));

        assertEquals(APPROVED, gateway.confirm(order));
        assertEquals(APPROVED, gateway.confirm(order));
        provider.verify();
    }

    @Test
    void recoversConfirmedPaymentWhenApprovalResponseIsLost() {
        provider.expect(requestTo(CONFIRM_URI)).andRespond(withServerError());
        provider.expect(requestTo(LOOKUP_URI))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess(DONE, MediaType.APPLICATION_JSON));

        assertEquals(APPROVED, gateway.confirm(order));
        provider.verify();
    }

    @Test
    void ambiguousOrMismatchingApprovalStaysPending() {
        provider.expect(requestTo(CONFIRM_URI)).andRespond(withSuccess(
                DONE.replace("6500", "10"), MediaType.APPLICATION_JSON));
        provider.expect(requestTo(LOOKUP_URI)).andRespond(withSuccess(
                DONE.replace("fixture-order", "different-order"), MediaType.APPLICATION_JSON));

        assertEquals(PENDING, gateway.confirm(order));
        provider.verify();
    }

    @Test
    void uncertainProviderErrorIsNotADecline() {
        provider.expect(requestTo(CONFIRM_URI)).andRespond(withStatus(HttpStatus.CONFLICT)
                .contentType(MediaType.APPLICATION_JSON)
                .body("{\"code\":\"IDEMPOTENT_REQUEST_PROCESSING\"}"));
        provider.expect(requestTo(LOOKUP_URI)).andRespond(withServerError());

        assertEquals(PENDING, gateway.confirm(order));
        provider.verify();
    }

    @Test
    void documentedCardRejectionIsDefinitiveWhenNotConflictingWithLookup() {
        provider.expect(requestTo(CONFIRM_URI)).andRespond(withStatus(HttpStatus.FORBIDDEN)
                .contentType(MediaType.APPLICATION_JSON)
                .body("{\"code\":\"REJECT_CARD_PAYMENT\",\"message\":\"fixture\"}"));
        provider.expect(requestTo(LOOKUP_URI)).andRespond(withResourceNotFound());

        assertEquals(DECLINED, gateway.confirm(order));
        provider.verify();
    }

    @Test
    void blankKeysAndLiveKeysNeverEnableTheGateway() {
        assertFalse(new TossTestGateway("").isEnabled());
        assertFalse(new TossTestGateway("live_sk_fixture_only").isEnabled());
        assertFalse(new TossTestGateway("test_ck_fixture_only").isEnabled());
    }
}
