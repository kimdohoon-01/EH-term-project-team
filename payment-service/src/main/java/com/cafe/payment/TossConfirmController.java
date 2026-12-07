package com.cafe.payment;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

@RestController
class TossConfirmController {
    private final TossTestGateway toss;
    private final byte[] internalKey;

    TossConfirmController(TossTestGateway toss, @Value("${app.internal-key}") String internalKey) {
        this.toss = toss;
        this.internalKey = internalKey.getBytes(StandardCharsets.UTF_8);
    }

    @PostMapping("/internal/toss/confirm")
    Confirmation confirm(@RequestHeader(value = "X-Internal-Key", defaultValue = "") String suppliedKey,
                         @Valid @RequestBody ConfirmBody body) {
        if (internalKey.length == 0
                || !MessageDigest.isEqual(internalKey, suppliedKey.getBytes(StandardCharsets.UTF_8))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "내부 서비스 요청만 허용됩니다.");
        }
        if (!toss.isEnabled()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "토스 테스트 결제가 설정되어 있지 않습니다.");
        }
        var request = new TossTestGateway.ConfirmRequest(body.orderId(), body.amount(), body.paymentKey());
        return new Confirmation(body.orderId(), body.amount(), toss.confirm(request), body.paymentKey());
    }

    record ConfirmBody(
            @NotBlank @Pattern(regexp = "[a-zA-Z0-9_=-]{6,64}") String orderId,
            @Positive @Max(500_000_000_000L) long amount,
            @NotBlank @Pattern(regexp = "[!-~]{1,200}") String paymentKey) {}

    record Confirmation(String orderId, long amount, TossTestGateway.ResultStatus status, String paymentKey) {}
}
