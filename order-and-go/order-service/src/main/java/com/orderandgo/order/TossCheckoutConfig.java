package com.orderandgo.order;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
class TossCheckoutConfig {
    private final String clientKey;

    TossCheckoutConfig(@Value("${app.toss-client-key:}") String clientKey) {
        this.clientKey = clientKey.matches("test_ck_[A-Za-z0-9_-]+") ? clientKey : null;
    }

    String clientKey() { return clientKey; }

    boolean enabled() { return clientKey != null; }
}
