package com.orderandgo.order;

import com.orderandgo.common.ApiException;
import com.orderandgo.common.Contracts.MenuItem;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class CafeAiControllerTest {
    GemmaClient gemma;
    RemoteServices remote;
    OrderStore store;
    StaffAccess access;
    CafeAiController api;
    HttpServletRequest request;

    @BeforeEach void setup(){
        gemma=mock(GemmaClient.class);remote=mock(RemoteServices.class);store=mock(OrderStore.class);
        access=mock(StaffAccess.class);request=mock(HttpServletRequest.class);
        api=new CafeAiController(gemma,remote,store,access);
        when(remote.menus()).thenReturn(List.of(
            new MenuItem("1","아메리카노","COFFEE","",3500,4),
            new MenuItem("2","쿠키","DESSERT","",2500,7),
            new MenuItem("3","라떼","COFFEE","",5000,0),
            new MenuItem("4","케이크","DESSERT","",6500,2)));
        when(gemma.generate(anyString(),anyList())).thenAnswer(invocation->{
            List<String> choices=invocation.getArgument(1);
            return new GemmaClient.Generated("gemma3:4b",choices.get(0),"테스트 응답",10);
        });
    }

    @Test void recommendationExcludesUnavailableAndOverBudget(){
        var out=api.customer(new CafeAiController.CustomerRequest(CafeAiController.CustomerMode.MENU,"커피",4000,List.of()));
        assertEquals("1",out.menus().get(0).id());
        verify(gemma).generate(anyString(),eq(List.of("1","2")));
        assertEquals("gemma3:4b",out.model());
    }
    @Test void pairIsRealAffordableDrinkAndDessert(){
        var out=api.customer(new CafeAiController.CustomerRequest(CafeAiController.CustomerMode.PAIR,"커피와 디저트",6000,List.of()));
        assertEquals(List.of("1","2"),out.menus().stream().map(MenuItem::id).toList());
        assertEquals("6,000원",out.facts().get(0).value());
        verify(gemma).generate(anyString(),eq(List.of("1+2")));
    }
    @Test void noPairWithinBudgetHasNoInventedItems(){
        var out=api.customer(new CafeAiController.CustomerRequest(CafeAiController.CustomerMode.PAIR,"추천",3000,List.of()));
        assertTrue(out.menus().isEmpty());
        verify(gemma).generate(anyString(),eq(List.of("NONE")));
    }
    @Test void chatCanAnswerWithoutSelectingMenu(){
        doReturn(new GemmaClient.Generated("gemma3:4b","NONE","결제 후 픽업하세요.",12)).when(gemma).generate(anyString(),anyList());
        assertTrue(api.customer(new CafeAiController.CustomerRequest(CafeAiController.CustomerMode.CHAT,"어떻게 픽업해?",null,List.of())).menus().isEmpty());
    }
    @Test void staffAnalysisRequiresSession(){
        doThrow(new ApiException(403,"STAFF_ACCESS_DENIED","no")).when(access).requireStaff(request);
        assertThrows(ApiException.class,()->api.staff(new CafeAiController.StaffRequest(CafeAiController.StaffMode.SALES,null,null,null),request));
        verifyNoInteractions(gemma,store);
    }
    @Test void salesAndStockReportGroundedFacts(){
        when(store.salesSince(any(Instant.class))).thenReturn(new OrderStore.SalesSummary(2,7000,1,List.of(new OrderStore.SoldItem("1","아메리카노",2,7000))));
        when(remote.staffMenus()).thenReturn(List.of(new RemoteServices.PeerMenu(1,"아메리카노",3500,4,true,"COFFEE","")));
        var sales=api.staff(new CafeAiController.StaffRequest(CafeAiController.StaffMode.SALES,null,null,null),request);
        assertEquals("7,000원",sales.facts().get(1).value());
        var stock=api.staff(new CafeAiController.StaffRequest(CafeAiController.StaffMode.STOCK,null,null,null),request);
        assertEquals("1종",stock.facts().get(2).value());
    }
    @Test void descriptionUsesProvidedNameWithoutOrderData(){
        var out=api.staff(new CafeAiController.StaffRequest(CafeAiController.StaffMode.DESCRIPTION,"바닐라라떼","COFFEE","따뜻한"),request);
        assertFalse(out.answer().isBlank());
        verify(gemma).generate(contains("바닐라라떼"),eq(List.of("NONE")));
        verifyNoInteractions(store);
    }
}
