package com.cafe.menu;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:protected-menu;MODE=MySQL",
        "app.require-menu-key=true",
        "app.internal-key=protected-menu-test-key"
})
@AutoConfigureMockMvc
class ProtectedMenuApiTest {
    @Autowired
    MockMvc mvc;

    @Test
    void protectsInventoryWritesAndKeepsNewItemCategoryInPublicCatalog() throws Exception {
        String menu = "/api/menus";
        String header = "X-Internal-Key";
        String key = "protected-menu-test-key";
        String request = "{\"name\":\"Cookie\",\"price\":3000,\"stock\":5,\"category\":\"DESSERT\"}";

        mvc.perform(post(menu).contentType(MediaType.APPLICATION_JSON).content(request))
                .andExpect(status().isForbidden());
        mvc.perform(post(menu).header(header, "wrong").contentType(MediaType.APPLICATION_JSON).content(request))
                .andExpect(status().isForbidden());
        mvc.perform(post(menu).header(header, key).contentType(MediaType.APPLICATION_JSON).content(request))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.category").value("DESSERT"));
        mvc.perform(get(menu)).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].category").value("DESSERT"));
        mvc.perform(get(menu).param("includeInactive", "true"))
                .andExpect(status().isForbidden());
        mvc.perform(get(menu).param("includeInactive", "true").header(header, key))
                .andExpect(status().isOk());

        String reserve = "/api/stock/reservations/protected-menu-test";
        String items = "{\"items\":[{\"menuId\":1,\"quantity\":1}]}";
        mvc.perform(put(reserve).contentType(MediaType.APPLICATION_JSON).content(items))
                .andExpect(status().isForbidden());
        mvc.perform(put(reserve).header(header, key).contentType(MediaType.APPLICATION_JSON).content(items))
                .andExpect(status().isOk());
        mvc.perform(post(reserve + "/release")).andExpect(status().isForbidden());
        mvc.perform(post(reserve + "/release").header(header, key)).andExpect(status().isOk());
    }
}
