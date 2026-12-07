package com.orderandgo.order;

import com.orderandgo.common.ApiException;
import static com.orderandgo.common.Contracts.*;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping({"/api", "/shop/api"})
public class ApiController {
    private final RemoteServices remote;
    private final OrderService orders;
    private final OrderStore store;
    private final StaffAccess staff;
    private final TossCheckoutConfig toss;
    @Value("${app.allow-test-payment:false}") boolean allowTest;
    public ApiController(RemoteServices remote, OrderService orders, OrderStore store, StaffAccess staff, TossCheckoutConfig toss) {
        this.remote=remote;
        this.orders=orders;
        this.store=store;
        this.staff=staff;
        this.toss=toss;
    }
    @GetMapping("/config") public CheckoutConfig config(){return new CheckoutConfig(allowTest,toss.clientKey());}
    public record CheckoutConfig(boolean testPayments, String tossClientKey) {}
    @GetMapping("/menus") public List<MenuItem> menus(){return remote.menus();}
    @PostMapping("/auth/register")
    public AuthResponse register(@Valid @RequestBody RegisterRequest r) {
        if (staff.isStaffEmail(r.email())) {
            throw new ApiException(409, "STAFF_EMAIL_RESERVED", "이 이메일은 관리자 로그인에 사용돼요.");
        }
        return remote.register(r);
    }

    @PostMapping("/auth/login")
    public ResponseEntity<?> login(@Valid @RequestBody ShopLoginRequest r, HttpServletRequest request) {
        if (staff.isStaffLogin(r.email())) {
            staff.signIn(request, r.password());
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Map.of("staff", true));
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .body(remote.login(new LoginRequest(r.email(), r.password())));
    }

    public record ShopLoginRequest(@NotBlank @Size(max = 120) String email, @NotBlank String password) {}
    @GetMapping("/auth/me") public UserView me(@RequestHeader(value="Authorization",defaultValue="") String auth){return remote.me(auth);}
    @DeleteMapping("/auth/session") public Map<String,Boolean> logout(@RequestHeader(value="Authorization",defaultValue="") String auth){remote.logout(auth);return Map.of("success",true);}
    @PostMapping("/orders") public OrderView create(@RequestHeader(value="Authorization",defaultValue="") String auth,
        @RequestHeader(value="Idempotency-Key",defaultValue="") String key,@Valid @RequestBody OrderRequest r) {
        return orders.create(remote.me(auth).id(),key,r);
    }
    @PostMapping("/orders/{id}/toss/confirm")
    public OrderView confirmToss(@RequestHeader(value="Authorization",defaultValue="") String auth,
                                 @PathVariable String id, @Valid @RequestBody TossConfirmRequest request) {
        return orders.confirmToss(remote.me(auth).id(), id, request);
    }
    @PostMapping("/orders/{id}/toss/cancel")
    public OrderView cancelToss(@RequestHeader(value="Authorization",defaultValue="") String auth, @PathVariable String id) {
        return orders.cancelToss(remote.me(auth).id(), id);
    }
    @GetMapping("/orders") public List<OrderView> list(@RequestHeader(value="Authorization",defaultValue="") String auth){return store.list(remote.me(auth).id());}
    @GetMapping("/orders/{id}") public OrderView get(@RequestHeader(value="Authorization",defaultValue="") String auth,@PathVariable String id) {
        String userId=remote.me(auth).id();var order=store.find(id);
        if(!order.userId().equals(userId)) throw new ApiException(404,"NOT_FOUND","주문을 찾을 수 없습니다.");
        return order.view();
    }
    @GetMapping("/notifications") public List<NotificationView> notifications(@RequestHeader(value="Authorization",defaultValue="") String auth){return remote.notifications(remote.me(auth).id());}
    @PatchMapping("/notifications/{id}/read") public Map<String,Boolean> read(@RequestHeader(value="Authorization",defaultValue="") String auth,@PathVariable String id){remote.read(id,remote.me(auth).id());return Map.of("success",true);}
}
