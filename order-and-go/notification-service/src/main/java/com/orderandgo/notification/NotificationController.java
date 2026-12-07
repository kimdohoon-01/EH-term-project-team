package com.orderandgo.notification;

import com.orderandgo.common.ApiException;
import static com.orderandgo.common.Contracts.*;
import jakarta.validation.Valid;
import java.time.Instant;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/internal/notifications")
public class NotificationController {
    private final JdbcTemplate db;
    public NotificationController(JdbcTemplate db){this.db=db;}
    private record NotificationCopy(String title, String message) {}

    @PostMapping
    public Map<String,Boolean> create(@Valid @RequestBody NotificationRequest r) {
        var copy = switch (r.status()) {
            case "CONFIRMED" -> new NotificationCopy(
                "주문이 확정되었어요", "카페에서 주문을 확인했어요. 주문 내역을 확인해 주세요.");
            case "CANCELLED" -> new NotificationCopy(
                "주문이 취소되었어요", "주문이 취소되었어요. 사유는 주문 내역에서 확인할 수 있어요.");
            case "READY_FOR_PICKUP" -> new NotificationCopy(
                "픽업 준비가 완료됐어요", "주문하신 메뉴가 준비됐어요. 매장에서 받아 가세요.");
            default -> throw new ApiException(400, "INVALID_STATUS", "알림을 만들 수 없는 주문 상태입니다.");
        };
        try {
            db.update("INSERT INTO notifications(id,event_id,user_id,order_id,title,message,created_at) VALUES(?,?,?,?,?,?,?)",
                UUID.randomUUID().toString(), r.eventId(), r.userId(), r.orderId(), copy.title(), copy.message(),
                Instant.now().toString());
        } catch (DuplicateKeyException alreadyDelivered) {
            // 재전송은 중복 알림을 만들지 않는다.
        }
        return Map.of("accepted",true);
    }
    @GetMapping
    public List<NotificationView> list(@RequestParam String userId) {
        return db.query("SELECT * FROM notifications WHERE user_id=? ORDER BY created_at DESC LIMIT 100",
            (rs,n)->new NotificationView(rs.getString("id"),rs.getString("order_id"),rs.getString("title"),rs.getString("message"),rs.getBoolean("is_read"),rs.getString("created_at")),userId);
    }
    @PatchMapping("/{id}/read")
    public Map<String,Boolean> read(@PathVariable String id,@RequestParam String userId) {
        if(db.update("UPDATE notifications SET is_read=TRUE WHERE id=? AND user_id=?",id,userId)==0)
            throw new ApiException(404,"NOT_FOUND","알림을 찾을 수 없습니다.");
        return Map.of("success",true);
    }
}
