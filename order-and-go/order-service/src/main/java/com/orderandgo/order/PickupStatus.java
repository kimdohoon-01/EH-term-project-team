package com.orderandgo.order;

enum PickupStatus {
    PREPARING("CONFIRMED", "카페에서 주문하신 메뉴를 준비하고 있어요."),
    READY_FOR_PICKUP("PREPARING", "주문하신 메뉴가 준비됐어요. 매장에서 받아 가세요."),
    PICKED_UP("READY_FOR_PICKUP", "메뉴를 수령했어요.");

    final String previousStatus;
    final String message;

    PickupStatus(String previousStatus, String message) {
        this.previousStatus = previousStatus;
        this.message = message;
    }
}
