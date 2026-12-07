package com.orderandgo.notification;

import static com.orderandgo.common.Contracts.*;
import static org.junit.jupiter.api.Assertions.*;
import com.orderandgo.common.ApiException;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.core.io.ClassPathResource;

class NotificationControllerTest {
    private NotificationController notifications;

    @BeforeEach void setUp() {
        var ds=new DriverManagerDataSource("jdbc:h2:mem:"+UUID.randomUUID()+";DB_CLOSE_DELAY=-1","sa","");
        new ResourceDatabasePopulator(new ClassPathResource("schema.sql")).execute(ds);
        notifications=new NotificationController(new JdbcTemplate(ds));
    }

    @Test void eventsAreDeduplicatedAndOnlyOwnerCanMarkRead(){
        var event=new NotificationRequest("order:CONFIRMED","owner","order","CONFIRMED");
        notifications.create(event);notifications.create(event);assertEquals(1,notifications.list("owner").size());
        var id=notifications.list("owner").get(0).id();
        assertThrows(ApiException.class,()->notifications.read(id,"someone-else"));
        notifications.read(id,"owner");assertTrue(notifications.list("owner").get(0).read());
    }

    @Test void pickupReadyIsSeparateFromConfirmationAndDeduplicatesRetries() {
        notifications.create(new NotificationRequest("order:CONFIRMED", "owner", "order", "CONFIRMED"));
        var ready = new NotificationRequest("order:READY_FOR_PICKUP", "owner", "order", "READY_FOR_PICKUP");
        notifications.create(ready);
        notifications.create(ready);

        var messages = notifications.list("owner");
        assertEquals(2, messages.size());
        var pickup = messages.stream()
            .filter(message -> message.title().equals("픽업 준비가 완료됐어요"))
            .findFirst()
            .orElseThrow();
        assertEquals("order", pickup.orderId());
        assertEquals("주문하신 메뉴가 준비됐어요. 매장에서 받아 가세요.", pickup.message());
        assertFalse(pickup.read());
        assertTrue(notifications.list("someone-else").isEmpty());
    }
}
