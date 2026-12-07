package com.orderandgo.order;

import com.orderandgo.common.ApiException;
import static com.orderandgo.common.Contracts.*;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** 단일 인스턴스용 순차 오케스트레이션. 각 외부 변경은 orderId로 멱등 처리한다. */
@Service
public class OrderService {
    private static final Logger log=LoggerFactory.getLogger(OrderService.class);
    private static final Duration TOSS_CHECKOUT_WINDOW = Duration.ofMinutes(10);
    private final OrderStore store;
    private final RemoteServices remote;
    private final boolean allowTest;
    private final TossCheckoutConfig toss;
    public OrderService(OrderStore store, RemoteServices remote,
                        @Value("${app.allow-test-payment:false}") boolean allowTest, TossCheckoutConfig toss) {
        this.store=store;this.remote=remote;this.allowTest=allowTest;this.toss=toss;
    }
    public synchronized OrderView create(String userId,String key,OrderRequest r) {
        if(key==null || !key.matches("[A-Za-z0-9_-]{8,100}")) throw new ApiException(400,"IDEMPOTENCY_REQUIRED","주문 요청 식별자가 필요합니다.");
        if(!allowTest && r.paymentMethod().equals("TEST_DECLINE")) throw new ApiException(400,"TEST_DISABLED","결제 실패 시연이 꺼져 있어요.");
        if(r.paymentMethod().equals("TOSS_TEST") && !toss.enabled())
            throw new ApiException(503, "TOSS_TEST_DISABLED", "결제를 시작할 수 없어요. 잠시 후 다시 시도해 주세요.");
        if(r.items().stream().map(CartItem::menuId).distinct().count()!=r.items().size()) throw new ApiException(400,"DUPLICATE_MENU","같은 메뉴는 수량으로 합쳐 주세요.");
        String fingerprint=r.paymentMethod()+":"+r.items().stream().sorted(Comparator.comparing(CartItem::menuId))
            .map(i->i.menuId()+"="+i.quantity()).collect(Collectors.joining(","));
        var previous=store.byKey(userId,key);
        if(previous.isPresent()) {
            if(!previous.get().fingerprint().equals(fingerprint)) throw new ApiException(409,"KEY_REUSED","같은 요청 식별자로 다른 주문을 보낼 수 없습니다.");
            return store.find(previous.get().id()).view();
        }
        remote.validateItems(r.items());
        String id=store.create(userId,key,fingerprint,r);
        process(id);
        return store.find(id).view();
    }
    public synchronized void process(String id) {
        var order=store.find(id);
        String status=order.view().status();
        if(status.equals("LEGACY_REVIEW")) return;
        if(Set.of("CREATED","STOCK_PENDING").contains(status)) {
            try {
                var r=remote.reserve(new ReserveRequest(id,order.view().items().stream().map(i->new CartItem(i.menuId(),i.quantity())).toList()));
                if(!r.status().equals("RESERVED")) {store.state(id,"CANCELLED","재고 확보가 취소된 주문입니다.");deliver(id);return;}
                store.reserved(id,r);
            } catch(RestClientResponseException e) {
                if(Set.of(400,404,409).contains(e.getStatusCode().value())) {
                    store.state(id,"CANCELLED","메뉴가 없거나 재고가 부족하여 주문이 취소되었어요.");deliver(id);return;
                }
                store.state(id,"STOCK_PENDING","재고 처리 결과를 확인하고 있어요.");return;
            } catch(RestClientException e) {store.state(id,"STOCK_PENDING","재고 처리 결과를 확인하고 있어요.");return;}
            order=store.find(id);status=order.view().status();
        }
        if(order.method().equals("TOSS_TEST")) {
            if (status.equals("STOCK_RESERVED")) {
                store.changeState(id, "STOCK_RESERVED", "AWAITING_TOSS", "결제를 기다리고 있어요.");
                order = store.find(id);
                status = order.view().status();
            }
            if (status.equals("AWAITING_TOSS")) {
                if (!tossExpired(order)) return;
                store.changeState(id, "AWAITING_TOSS", "CANCEL_PENDING", "결제 시간이 지나 재고를 복구하고 있어요.");
                status = store.find(id).view().status();
            }
            if (status.equals("TOSS_CONFIRMING")) {
                processTossConfirmation(order);
                status = store.find(id).view().status();
            }
        } else if(Set.of("STOCK_RESERVED","PAYMENT_PENDING").contains(status)) {
            // 요청 전에 기록한다. 결제 응답 유실 시 재고를 바로 복구하면 안 된다.
            store.state(id,"PAYMENT_PENDING","결제 결과를 확인하고 있어요.");
            try {
                var payment=remote.pay(new PaymentRequest(id,order.view().total(),order.method()));
                if(payment.status().equals("APPROVED")) store.state(id,"CONFIRMED","결제가 완료되어 주문이 확정되었어요.");
                else if(payment.status().equals("DECLINED")) store.state(id,"CANCEL_PENDING","결제가 실패하여 재고를 복구하고 있어요.");
                else return;
            } catch(RestClientException e) {return;}
            status=store.find(id).view().status();
        }
        if(status.equals("CANCEL_PENDING")) {
            try {
                remote.release(id);
                store.changeState(id, "CANCEL_PENDING", "CANCELLED",
                    "결제가 완료되지 않아 주문을 취소하고 재고를 복구했어요.");
            }
            catch(RestClientException e) {return;}
        }
        deliver(id);
    }

    public synchronized OrderView confirmToss(String userId, String id, TossConfirmRequest request) {
        var order = ownedTossOrder(userId, id);
        if (order.view().total() != request.amount()) {
            throw new ApiException(409, "TOSS_AMOUNT_MISMATCH", "결제 금액이 주문 금액과 일치하지 않아요.");
        }
        if (order.view().status().equals("AWAITING_TOSS")) {
            if (tossExpired(order)) {
                process(id);
                return store.find(id).view();
            }
            try {
                store.startTossConfirmation(id, request.paymentKey());
            } catch (DuplicateKeyException duplicate) {
                throw new ApiException(409, "TOSS_PAYMENT_KEY_REUSED", "이미 접수된 결제 정보예요.");
            }
        }

        var paymentKey = store.tossPaymentKey(id);
        var current = store.find(id).view();
        if (paymentKey.isEmpty()) {
            if (Set.of("CANCEL_PENDING", "CANCELLED").contains(current.status())) return current;
            throw new ApiException(409, "TOSS_NOT_READY", "현재 주문은 결제를 승인할 수 있는 상태가 아니에요.");
        }
        if (!paymentKey.get().equals(request.paymentKey())) {
            throw new ApiException(409, "TOSS_PAYMENT_KEY_MISMATCH", "이미 확인 중인 결제 정보와 일치하지 않아요.");
        }
        if (current.status().equals("TOSS_CONFIRMING")) process(id);
        return store.find(id).view();
    }

    public synchronized OrderView cancelToss(String userId, String id) {
        var order = ownedTossOrder(userId, id);
        if (order.view().status().equals("AWAITING_TOSS")) {
            store.changeState(id, "AWAITING_TOSS", "CANCEL_PENDING", "결제를 닫아 재고를 복구하고 있어요.");
        }
        var current = store.find(id).view();
        if (current.status().equals("CANCEL_PENDING")) {
            process(id);
            return store.find(id).view();
        }
        // While approval is uncertain or completed, a browser return must never release stock.
        return current;
    }

    private OrderStore.StoredOrder ownedTossOrder(String userId, String id) {
        var order = store.find(id);
        if (!order.userId().equals(userId) || !order.method().equals("TOSS_TEST")) {
            throw new ApiException(404, "NOT_FOUND", "결제할 주문을 찾을 수 없어요.");
        }
        return order;
    }

    private boolean tossExpired(OrderStore.StoredOrder order) {
        return !Instant.now().isBefore(Instant.parse(order.view().createdAt()).plus(TOSS_CHECKOUT_WINDOW));
    }

    private void processTossConfirmation(OrderStore.StoredOrder order) {
        String id = order.id();
        var key = store.tossPaymentKey(id);
        if (key.isEmpty()) return;

        try {
            var result = remote.confirmToss(id, order.view().total(), key.get());
            if (result == null || !id.equals(result.orderId()) || result.amount() != order.view().total()
                || !key.get().equals(result.paymentKey())) return;
            if ("APPROVED".equals(result.status())) {
                store.changeState(id, "TOSS_CONFIRMING", "CONFIRMED", "결제가 승인되어 주문이 확정됐어요.");
            } else if ("DECLINED".equals(result.status())) {
                store.changeState(id, "TOSS_CONFIRMING", "CANCEL_PENDING", "결제가 승인되지 않아 주문을 취소하고 있어요.");
            }
        } catch (RestClientException e) {
            // Retain the original provider key for a safe retry after an ambiguous response.
            log.info("토스 테스트 결제 결과 재확인 대기: {}", id);
        }
    }
    public synchronized OrderView updatePickup(String id, PickupStatus next) {
        var current = store.find(id).view();
        if (!current.status().equals(next.name())) {
            if (!store.advancePickup(id, next)) {
                throw new ApiException(409, "INVALID_PICKUP_STATUS", "현재 주문 상태에서는 이 단계로 변경할 수 없어요.");
            }
        }
        deliver(id);
        return store.find(id).view();
    }

    private void deliver(String id) {
        var order = store.find(id);
        if (order.view().notificationSent()) return;

        String status = order.view().status();
        String purchaseOutcome = switch (status) {
            case "CANCELLED" -> "CANCELLED";
            case "CONFIRMED", "PREPARING", "READY_FOR_PICKUP", "PICKED_UP" -> "CONFIRMED";
            default -> null;
        };
        if (purchaseOutcome == null) return;

        try {
            // The same event ID keeps retries and pickup transitions from duplicating alerts.
            sendNotification(order, purchaseOutcome);
            if (status.equals("READY_FOR_PICKUP") || status.equals("PICKED_UP")) {
                sendNotification(order, "READY_FOR_PICKUP");
            }
            store.notified(id, status);
        } catch (RestClientException e) {
            log.info("알림 재전송 대기: {}", id);
        }
    }

    private void sendNotification(OrderStore.StoredOrder order, String status) {
        String id = order.id();
        remote.notify(new NotificationRequest(id + ":" + status, order.userId(), id, status));
    }
    @Scheduled(fixedDelayString="${app.retry-delay-ms:5000}",initialDelay=5000)
    public void retryPending() {
        retryOrders(store.pending());
    }

    @Scheduled(fixedDelayString="${app.toss-retry-delay-ms:20000}", initialDelay=20000)
    public void retryToss() {
        retryOrders(store.pendingToss(Instant.now().minus(TOSS_CHECKOUT_WINDOW)));
    }

    private void retryOrders(List<String> ids) {
        for(String id:ids) {
            try {process(id);} catch(Exception e) {log.warn("주문 {} 재처리 보류: {}",id,e.getClass().getSimpleName());}
        }
    }
}
