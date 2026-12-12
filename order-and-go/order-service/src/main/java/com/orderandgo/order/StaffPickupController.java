package com.orderandgo.order;

import com.orderandgo.common.Contracts.OrderView;
import com.orderandgo.order.RemoteServices.MenuRegistration;
import com.orderandgo.order.RemoteServices.PeerMenu;
import com.orderandgo.order.RemoteServices.StockUpdate;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import java.util.Map;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/shop/api/staff")
public class StaffPickupController {
    private final OrderStore store;
    private final OrderService orders;
    private final StaffAccess staff;
    private final RemoteServices remote;

    public StaffPickupController(OrderStore store, OrderService orders, StaffAccess staff, RemoteServices remote) {
        this.store = store;
        this.orders = orders;
        this.staff = staff;
        this.remote = remote;
    }

    @GetMapping("/session")
    public ResponseEntity<Map<String, Boolean>> session(HttpServletRequest request) {
        staff.requireStaff(request);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Map.of("staff", true));
    }

    @DeleteMapping("/session")
    public ResponseEntity<Void> logout(HttpServletRequest request) {
        staff.signOut(request);
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }

    @GetMapping("/orders")
    public ResponseEntity<List<OrderView>> list(HttpServletRequest request) {
        staff.requireStaff(request);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(store.pickupQueue());
    }

    @GetMapping("/orders/history")
    public ResponseEntity<List<OrderView>> history(HttpServletRequest request) {
        staff.requireStaff(request);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(store.orderHistory());
    }

    @GetMapping("/menus")
    public ResponseEntity<List<PeerMenu>> menus(HttpServletRequest request) {
        staff.requireStaff(request);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(remote.staffMenus());
    }

    @PostMapping("/menus")
    public ResponseEntity<PeerMenu> registerMenu(HttpServletRequest request,
                                                  @Valid @RequestBody MenuRegistration menu) {
        staff.requireStaff(request);
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore())
            .body(remote.registerMenu(menu));
    }

    @PatchMapping("/menus/{id}/stock")
    public ResponseEntity<PeerMenu> updateStock(HttpServletRequest request, @PathVariable long id,
                                                @Valid @RequestBody StockUpdate update) {
        staff.requireStaff(request);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(remote.updateStock(id, update));
    }

    @DeleteMapping("/menus/{id}")
    public ResponseEntity<Void> removeMenu(HttpServletRequest request, @PathVariable long id) {
        staff.requireStaff(request);
        remote.removeMenu(id);
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }

    @PatchMapping("/orders/{id}/pickup")
    public ResponseEntity<OrderView> update(HttpServletRequest request,
                                            @PathVariable String id, @Valid @RequestBody PickupUpdate update) {
        staff.requireStaff(request);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .body(orders.updatePickup(id, update.status()));
    }

    public record PickupUpdate(@NotNull PickupStatus status) {}
}
