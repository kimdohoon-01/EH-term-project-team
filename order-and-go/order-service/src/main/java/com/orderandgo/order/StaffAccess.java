package com.orderandgo.order;

import com.orderandgo.common.ApiException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
class StaffAccess {
    private static final String LOGIN_ID = "admin";
    private static final String SESSION_ATTRIBUTE = StaffAccess.class.getName();
    private static final int SESSION_IDLE_SECONDS = 30 * 60;
    private final String email;
    private final byte[] password;

    StaffAccess(@Value("${app.staff-email}") String email,
                @Value("${app.staff-key:}") String password) {
        this.email = email.strip();
        this.password = password.matches("[!-~]{10,128}")
            ? password.getBytes(StandardCharsets.UTF_8)
            : new byte[0];
    }

    boolean isStaffEmail(String candidate) {
        return email.equalsIgnoreCase(candidate.strip());
    }

    boolean isStaffLogin(String candidate) {
        return LOGIN_ID.equalsIgnoreCase(candidate.strip()) || isStaffEmail(candidate);
    }

    void signIn(HttpServletRequest request, String candidate) {
        if (password.length == 0 || !MessageDigest.isEqual(password, candidate.getBytes(StandardCharsets.UTF_8))) {
            throw new ApiException(401, "INVALID_CREDENTIALS", "아이디 또는 비밀번호를 확인해 주세요.");
        }

        HttpSession existing = request.getSession(false);
        if (existing != null) existing.invalidate();
        HttpSession session = request.getSession(true);
        session.setMaxInactiveInterval(SESSION_IDLE_SECONDS);
        session.setAttribute(SESSION_ATTRIBUTE, Boolean.TRUE);
    }

    void requireStaff(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        if (session == null || !Boolean.TRUE.equals(session.getAttribute(SESSION_ATTRIBUTE))) {
            throw new ApiException(403, "STAFF_ACCESS_DENIED", "관리자 계정으로 로그인해 주세요.");
        }
    }

    void signOut(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        if (session != null) session.invalidate();
    }
}
