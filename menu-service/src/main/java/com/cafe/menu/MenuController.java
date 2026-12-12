package com.cafe.menu;

import static com.cafe.menu.MenuAccess.HEADER;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.List;

@RestController
@RequestMapping("/api/menus")
class MenuController {
    private static final RowMapper<MenuItem> MENU = (row, index) -> new MenuItem(
            row.getLong("id"), row.getString("name"), row.getInt("price"),
            row.getLong("stock"), row.getBoolean("active"), Category.valueOf(row.getString("category")),
            row.getString("description"));
    private static final String SELECT_MENU = """
            SELECT m.id, m.name, m.price, m.stock, m.active, COALESCE(c.category, 'MENU') AS category,
                COALESCE(d.description, '') AS description
            FROM menu_items m LEFT JOIN menu_item_categories c ON c.menu_id = m.id
            LEFT JOIN menu_item_descriptions d ON d.menu_id = m.id
            """;

    private final JdbcClient db;
    private final MenuUpdates menuUpdates;
    private final MenuAccess access;
    private final TransactionTemplate transactions;

    MenuController(JdbcClient db, MenuUpdates menuUpdates, MenuAccess access, TransactionTemplate transactions) {
        this.db = db;
        this.menuUpdates = menuUpdates;
        this.access = access;
        this.transactions = transactions;
    }

    @GetMapping(path = "/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    SseEmitter events() {
        return menuUpdates.subscribe();
    }

    @GetMapping
    List<MenuItem> list(@RequestParam(defaultValue = "false") boolean includeInactive,
                        @RequestHeader(value = HEADER, required = false) String key) {
        if (includeInactive) access.requireIfEnabled(key);
        return db.sql(SELECT_MENU + """
                WHERE m.active = TRUE OR :includeInactive = TRUE
                ORDER BY m.id
                """).param("includeInactive", includeInactive).query(MENU).list();
    }

    @GetMapping("/{id}")
    MenuItem find(@PathVariable long id) {
        return db.sql(SELECT_MENU + "WHERE m.id = :id")
                .param("id", id).query(MENU).optional()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "메뉴를 찾을 수 없습니다."));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    MenuItem create(@Valid @RequestBody CreateMenu request,
                    @RequestHeader(value = HEADER, required = false) String key) {
        access.requireIfEnabled(key);
        MenuItem item = transactions.execute(transaction -> {
            var generatedKey = new GeneratedKeyHolder();
            db.sql("INSERT INTO menu_items (name, price, stock, active) VALUES (:name, :price, :stock, TRUE)")
                    .param("name", request.name().strip()).param("price", request.price())
                    .param("stock", request.stock()).update(generatedKey, "id");
            long id = generatedKey.getKey().longValue();
            if (request.category() != null && request.category() != Category.MENU) {
                db.sql("INSERT INTO menu_item_categories (menu_id, category) VALUES (:id, :category)")
                        .param("id", id).param("category", request.category().name()).update();
            }
            if (request.description() != null && !request.description().isBlank()) {
                db.sql("INSERT INTO menu_item_descriptions (menu_id, description) VALUES (:id, :description)")
                        .param("id", id).param("description", request.description().strip()).update();
            }
            return find(id);
        });
        menuUpdates.menuChanged();
        return item;
    }

    @PutMapping("/{id}")
    MenuItem edit(@PathVariable long id, @Valid @RequestBody EditMenu request,
                  @RequestHeader(value = HEADER, required = false) String key) {
        access.requireIfEnabled(key);
        db.sql("UPDATE menu_items SET name = :name, price = :price, active = :active WHERE id = :id")
                .param("name", request.name().strip()).param("price", request.price())
                .param("active", request.active()).param("id", id).update();
        MenuItem item = find(id);
        menuUpdates.menuChanged();
        return item;
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void removeFromSale(@PathVariable long id, @RequestHeader(value = HEADER, required = false) String key) {
        access.requireIfEnabled(key);
        int updated = db.sql("UPDATE menu_items SET active = FALSE WHERE id = :id")
                .param("id", id).update();
        if (updated == 0) {
            find(id);
        }
        menuUpdates.menuChanged();
    }

    @PostMapping("/{id}/stock-adjustments")
    MenuItem adjustStock(@PathVariable long id, @Valid @RequestBody StockAdjustment request,
                         @RequestHeader(value = HEADER, required = false) String key) {
        access.requireIfEnabled(key);
        int updated = db.sql("""
                UPDATE menu_items SET stock = stock + :delta
                WHERE id = :id AND stock + :delta >= 0
                """).param("delta", request.delta()).param("id", id).update();
        MenuItem item = find(id);
        if (updated == 0 && request.delta() != 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "조정할 재고가 부족합니다.");
        }
        menuUpdates.menuChanged();
        return item;
    }

    @PatchMapping("/{id}/stock")
    MenuItem setStock(@PathVariable long id, @Valid @RequestBody SetStock request,
                      @RequestHeader(value = HEADER, required = false) String key) {
        access.requireInternalKey(key);
        int updated = db.sql("UPDATE menu_items SET stock = :stock WHERE id = :id AND stock = :expectedStock")
                .param("id", id).param("stock", request.stock()).param("expectedStock", request.expectedStock())
                .update();
        MenuItem item = find(id);
        if (updated == 0) {
            if (item.stock() == request.expectedStock() && item.stock() == request.stock()) return item;
            throw new ResponseStatusException(HttpStatus.CONFLICT, "재고가 변경되었습니다. 최신 재고를 확인해 주세요.");
        }
        menuUpdates.menuChanged();
        return item;
    }

    enum Category { COFFEE, NON_COFFEE, DESSERT, MENU }

    record MenuItem(long id, String name, int price, long stock, boolean active, Category category, String description) {}

    record CreateMenu(
            @NotBlank @Size(max = 80) String name,
            @NotNull @Min(1) @Max(1_000_000) Integer price,
            @NotNull @Min(0) @Max(1_000_000) Integer stock,
            Category category,
            @Size(max = 300) String description) {}

    record EditMenu(
            @NotBlank @Size(max = 80) String name,
            @NotNull @Min(1) @Max(1_000_000) Integer price,
            @NotNull Boolean active) {}

    record StockAdjustment(@NotNull @Min(-1_000_000) @Max(1_000_000) Integer delta) {}

    record SetStock(@NotNull @Min(0) @Max(1_000_000) Long stock, @NotNull @Min(0) Long expectedStock) {}
}
