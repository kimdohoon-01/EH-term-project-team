# 통합 API 계약

## 브라우저 → 오더 (8080)

| 메서드·경로 | 내용 |
|---|---|
| POST /api/auth/register | email, password, name, address, addressDetail(선택) → accessToken, user |
| POST /api/auth/login | email, password → accessToken, user. 관리자 로그인은 email 필드에 admin 입력 |
| GET /api/auth/me | 현재 회원 |
| DELETE /api/auth/session | 로그아웃 |
| GET /api/menus | 활성 메뉴 |
| POST /api/orders | 주문 생성 |
| GET /api/orders | 내 주문 목록 |
| GET /api/orders/{id} | 내 주문 |
| GET /api/notifications | 내 알림 |
| PATCH /api/notifications/{id}/read | 읽음 처리 |

회원 전용 요청은 `Authorization: Bearer {accessToken}`을 사용합니다. 주문에는 8~100자의 영문·숫자·밑줄·하이픈으로 된 `Idempotency-Key`가 필요합니다. 같은 주문의 재시도에는 같은 키·본문을 사용합니다. 키를 재사용하면서 본문을 바꾸면 409입니다.

```json
{"items":[{"menuId":"1","quantity":2}],"paymentMethod":"CARD"}
```

브라우저에서 메뉴 ID는 양의 정수 문자열입니다. 최대 20종, 종류별 1~20개를 주문합니다. 가격은 받지 않고 재고 예약 결과로 확정합니다. 로컬 시연용 `TEST_DECLINE`은 team 프로필에서는 거절됩니다.

주문 접수 후 결과는 HTTP 200의 status로 확인합니다. CONFIRMED=확정, CANCELLED=취소, STOCK_PENDING/PAYMENT_PENDING/CANCEL_PENDING=재확인 중입니다. LEGACY_REVIEW는 이전 대체 서비스에서 미완료 상태로 남은 주문입니다.

## 토스 테스트 결제

`GET /shop/api/config`가 `tossClientKey`를 반환하면 `paymentMethod: "TOSS_TEST"`로 주문을 만들 수 있습니다. 재고가 확보된 주문의 상태는 `AWAITING_TOSS`이며, 반환된 `id`와 `total`로 결제창을 엽니다.

| 메서드·경로 | 내용 |
|---|---|
| POST /shop/api/orders/{id}/toss/confirm | 주문자가 인증 결과 `{paymentKey, amount}`를 제출합니다. 서버 주문 금액과 일치해야 합니다. |
| POST /shop/api/orders/{id}/toss/cancel | 주문자가 승인 시도 전 결제를 닫거나 취소하면 재고를 복구합니다. |

오더가 내부 `/internal/toss/confirm`에 승인 요청을 전달합니다. 승인 결과가 불명확하면 `TOSS_CONFIRMING` 상태에서 같은 요청을 재확인합니다. 승인 결과로 확정된 주문만 직원 화면에 표시됩니다.

## 관리자 화면

로그인 요청의 `email`에 관리자 아이디 `admin`을 넣고 비밀번호를 보냅니다. 관리자 로그인 응답은 `{"staff":true}`와 `HttpOnly` 세션 쿠키를 반환합니다. 관리자 요청에 이 쿠키를 사용합니다.

| 메서드·경로 | 내용 |
|---|---|
| GET /shop/api/staff/session | 관리자 로그인 확인 |
| DELETE /shop/api/staff/session | 관리자 로그아웃 |
| GET /shop/api/staff/orders | 수령을 기다리는 결제 확정 주문 최대 100건 |
| GET /shop/api/staff/orders/history | 전체 주문 내역, 최신 주문순 |
| PATCH /shop/api/staff/orders/{id}/pickup | JSON 본문의 `status`에 다음 단계 지정 |
| GET /shop/api/staff/menus | 관리자용 메뉴 목록과 재고 |
| POST /shop/api/staff/menus | `name`, `category`, `price`, `stock`으로 메뉴 등록 |
| PATCH /shop/api/staff/menus/{id}/stock | `stock`을 저장하고 조회한 `expectedStock`이 현재 수량과 다르면 409 반환 |

주문은 `CONFIRMED → PREPARING → READY_FOR_PICKUP → PICKED_UP` 순서로 진행합니다. 같은 상태를 다시 보내면 현재 주문을 반환하며 단계를 건너뛰거나 취소 주문을 변경하면 409입니다. `READY_FOR_PICKUP`이 되면 손님에게 픽업 준비 알림이 한 번 표시됩니다.

## 오더 → 규아 메뉴 (8082)

GET `/api/menus` 응답:

```json
[{"id":1,"name":"아메리카노","price":3500,"stock":30,"active":true,"category":"COFFEE"}]
```

오더는 ID를 문자열로 변환하고 카테고리를 전달합니다. 분류가 저장된 메뉴는 `COFFEE`, `NON_COFFEE`, `DESSERT`를 반환하며 기본값은 `MENU`입니다.

PUT `/api/stock/reservations/{orderId}` 요청:

```json
{"items":[{"menuId":1,"quantity":2}]}
```

응답:

```json
{"orderId":"주문 UUID","status":"RESERVED","items":[{"menuId":1,"quantity":2,"unitPrice":3500}],"totalAmount":7000}
```

이름은 차감 전 GET `/api/menus/{id}`로 조회하고, 가격·합계는 예약 응답을 검증한 뒤 저장합니다. 같은 주문 ID와 동일 품목·수량은 추가 차감하지 않습니다. 재고 부족은 409이며 여러 품목 차감은 한 트랜잭션입니다.

POST `/api/stock/reservations/{orderId}/release`는 본문 없이 재고를 복구합니다. 응답 status=RELEASED를 확인한 뒤 주문을 취소합니다. 반복 호출해도 한 번만 복구합니다. GET `/api/stock/reservations/{orderId}`로 확인할 수 있습니다. 메뉴 서비스 자체는 결제 상태를 확인하지 않으므로 오더가 명확한 결제 실패 후에만 복구를 요청합니다.

메뉴 관리: POST `/api/menus` (name, category, price, stock), PUT `/api/menus/{id}` (name, price, active), PATCH `/api/menus/{id}/stock` (stock, expectedStock), POST `/api/menus/{id}/stock-adjustments` (delta). GET 목록의 includeInactive=true는 비활성 메뉴도 포함합니다.

## 오더 → 규아 페이먼트 (8084)

POST `/api/payments`:

```json
{"orderId":"주문 UUID","amount":7000,"simulate":"SUCCESS"}
```

```json
{"orderId":"주문 UUID","amount":7000,"status":"SUCCEEDED","failureReason":null,"processedAt":"2026-11-16T00:00:00Z"}
```

CARD는 SUCCESS, TEST_DECLINE은 FAILURE로 변환합니다. SUCCEEDED는 내부 APPROVED, FAILED는 내부 DECLINED로 변환합니다. 주문 ID·금액이 다르거나 응답이 없으면 바로 취소하지 않습니다. 알 수 없는 상태도 확인 중으로 유지합니다.

같은 주문 ID·금액의 재요청은 기존 결과를 반환합니다. simulate를 바꿔도 기존 결과가 유지됩니다. 금액이 바뀌면 409입니다. GET `/api/payments/{orderId}`로 조회합니다. 실제 PG를 호출하지 않는 시연용 구현입니다.

## 오더 → 알림 (8083)

POST `/internal/notifications`는 eventId, userId, orderId, status(CONFIRMED/CANCELLED/READY_FOR_PICKUP)를 받습니다. 같은 eventId는 한 번 저장합니다. GET `/internal/notifications?userId=...`, PATCH `/internal/notifications/{id}/read?userId=...`는 오더가 인증한 회원 ID로 호출합니다.

도훈 서비스의 `/internal/*`와 토스 승인, 통합 실행 시 메뉴 관리와 재고 예약은 X-Internal-Key를 사용합니다. 기본 로컬 실행은 모든 서비스를 127.0.0.1에 바인딩합니다.

회원가입: address는 5~200자, addressDetail은 선택이며 최대 100자입니다. 비밀번호는 ASCII 영문·숫자·특수문자를 포함하고 공백 없는 8~72자입니다. 기존 회원 로그인에는 새 규칙을 소급 적용하지 않습니다. 주소는 user_addresses에 저장하고 주문·알림 응답에 포함하지 않습니다.
