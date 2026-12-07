package com.cafe.menu;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
class MenuAccess {
    static final String HEADER = "X-Internal-Key";

    private final boolean enabled;
    private final byte[] key;

    MenuAccess(@Value("${app.require-menu-key}") boolean enabled,
               @Value("${app.internal-key}") String key) {
        this.enabled = enabled;
        this.key = key.isBlank() ? new byte[0] : key.getBytes(StandardCharsets.UTF_8);
    }

    void requireIfEnabled(String suppliedKey) {
        if (enabled) requireInternalKey(suppliedKey);
    }

    void requireInternalKey(String suppliedKey) {
        if (key.length == 0 || suppliedKey == null ||
                !MessageDigest.isEqual(key, suppliedKey.getBytes(StandardCharsets.UTF_8))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "내부 서비스 요청만 허용됩니다.");
        }
    }
}
