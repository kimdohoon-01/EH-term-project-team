# 오더앤고 팀 프로젝트

**팀원:** 김도훈(유저·오더·알림), 이규아(메뉴·페이먼트)

## 기말평가용 실행 안내

최종 데모는 반드시 Docker Desktop의 쿠버네티스 클러스터에서 진행합니다. 아래 Docker 이미지 빌드 및 쿠버네티스 배포 절차를 먼저 실행합니다. PC를 다시 켠 경우 Docker Desktop을 시작하고 다음 명령으로 확인하세요.

```powershell
kubectl --context docker-desktop -n cafe-pickup get pods,svc,pvc
```

업무 마이크로서비스 5개, MySQL DB 5개, 게이트웨이 1개, Gemma AI 1개가 각각 Pod로 실행됩니다. 기본 네임스페이스의 Pod만 보는 `kubectl get pods` 대신 위 명령을 사용합니다. 게이트웨이의 NodePort는 30080이며 포트 포워딩 없이 접속합니다.

### 데모 화면 (8개)

| 구분 | 화면 | 접속 |
| --- | --- | --- |
| 고객 | 메뉴 조회·장바구니·주문 | [메뉴](http://localhost:30080/) |
| 고객 | 주문 내역 | [주문 내역](http://localhost:30080/?view=orders) |
| 고객 | 알림 | [알림](http://localhost:30080/?view=notifications) |
| 관리자 | 픽업 대기열·준비 상태 관리 | [픽업 관리](http://localhost:30080/pickup.html) |
| 관리자 | 메뉴 등록·재고 조정·판매 중지 | [메뉴·재고](http://localhost:30080/pickup.html?view=menus) |
| 관리자 | 전체 주문 내역 | [전체 주문](http://localhost:30080/pickup.html?view=history) |
| 고객 | Gemma AI 바리스타 | [AI 도우미](http://localhost:30080/?view=ai) |
| 관리자 | Gemma AI 운영 도우미 | [AI 분석](http://localhost:30080/pickup.html?view=ai) |

### Gemma AI (가산점)

고객은 메뉴 추천·카페 질문·음료와 디저트 조합 추천을, 관리자는 재고 분석·매출 분석·소개 문구 생성을 이용할 수 있습니다. 메뉴 등록 폼에서도 Gemma 소개를 생성하고 확인한 문구를 저장하면 고객 메뉴에 표시됩니다.
Spring Boot 주문 서비스가 실제 메뉴·재고와 최근 30일 확정 주문의 집계값을 제공하고, Kubernetes 내부의 Ollama `gemma-ai:8080` 서비스가 **Google Gemma 3 4B**로 답변을 생성합니다. AI 결과가 기존 주문·결제·재고를 직접 변경하지 않으며, 실제 모델 연결에 실패하면 실패 상태를 표시합니다. 관리자 분석은 관리자 로그인 후 이용하며 개인 정보나 결제 키를 AI로 보내지 않습니다.

```powershell
kubectl --context docker-desktop -n cafe-pickup get pods -l app=gemma-ai
kubectl --context docker-desktop -n cafe-pickup exec deployment/gemma-ai -- ollama list
```

최초 배포 때 모델을 다운로드하며, `gemma-model-data` PVC에 저장해 재시작 시 재사용합니다. 회사/학교 네트워크에 따라 처음 다운로드에 시간이 걸릴 수 있습니다. AI 연결 실패 중에도 일반 고객 주문 및 관리자 업무는 이용 가능합니다. [Gemma 모델](https://ollama.com/library/gemma3) · [Ollama API](https://docs.ollama.com/api/chat).

고객 회원가입·로그인도 제공됩니다. 관리자 화면을 이용하려면 고객 페이지의 로그인에서 아이디 `admin`과 쿠버네티스 관리자 비밀번호를 사용합니다. 신규 배포 시 관리자 Secret을 자동 생성하며, 기존 Secret은 유지합니다. 배포한 PC의 PowerShell에서 관리자 본인만 비밀번호를 확인하세요.

```powershell
$encoded = kubectl --context docker-desktop -n cafe-pickup get secret orderandgo-staff -o 'jsonpath={.data.access-key}'
[Text.Encoding]::UTF8.GetString([Convert]::FromBase64String($encoded))
```

### 5분 이내 데모 순서

배포 후 아래 명령으로 없는 예시 메뉴만 추가할 수 있습니다. 기존 메뉴, 재고, 판매 상태는 변경하지 않습니다.

```powershell
.\k8s\seed-demo-menu.ps1
```

정상 주문과 결제 실패를 재현하려면 [발표용 주문 화면](http://localhost:30080/?demo=1)을 사용합니다. 발표 모드에서만 장바구니에 정상·실패 모의 결제 선택이 나타납니다. 일반 화면과 토스 테스트 결제의 동작은 그대로 유지하며 실제 돈은 청구하지 않습니다.

1. 0:00–0:40 — 팀원·담당 기능 소개, 쿠버네티스 Pod/Service/PVC와 NodePort 주소 확인.
2. 0:40–1:30 — 관리자 메뉴 등록·재고 확인, 고객 메뉴에 반영되는 모습.
3. 1:30–2:30 — 고객 로그인, 정상 주문·결제, 재고 차감 및 주문 확정.
4. 2:30–3:30 — 발표용 실패 결제, 재고 복구·주문 취소·알림 확인.
5. 3:30–4:30 — 관리자 픽업 준비 단계 변경, 고객 알림과 전체 주문 화면 확인.
6. 4:30–4:50 — Gemma AI 고객 또는 관리자 화면과 생성 답변, 포장 대기시간 단축 등 활용성 설명.

팀 소스는 기말평가 과제란에 12월 16일 오후 5시까지 팀당 한 번 제출하고, 팀원 이름을 기재합니다. 위 흐름을 구두 설명하며 촬영한 5분 이내 실행 데모 영상은 교수님 메일로 별도 제출합니다.

---

Windows에서 다섯 서비스를 Java 프로세스로 실행하려면 팀 저장소 루트에서 다음 명령을 실행합니다. Windows 실행과 쿠버네티스 게이트웨이는 같은 PC의 8080을 사용합니다. 쿠버네티스 게이트웨이가 켜져 있으면 아래 쿠버네티스 접속 주소를 사용합니다.

```powershell
.\order-and-go\start-local.cmd -SeedDemo
```

주문 화면은 [8080](http://localhost:8080), 메뉴·재고 관리는 [8082](http://localhost:8082)에서 열립니다. [통합 실행 및 MySQL 설정](order-and-go/README.md)을 참고하세요.

---

# 카페 포장 미리 주문 · 메뉴와 페이먼트

규아 담당인 메뉴 서비스와 페이먼트 서비스를 Java 17과 Spring Boot로 구현한다. 메뉴는 HTML 관리 화면과 API를 제공하고 페이먼트는 결제 API를 제공한다. 쿠버네티스에서는 서비스별 MySQL DB와 PVC를 사용한다. 로컬 Java 실행은 서비스별 H2 파일 DB를 사용한다.

| 서비스 | 포트 | 기능 |
| --- | --- | --- |
| 메뉴 | 8080 | 메뉴 등록·조회·수정·판매 중지, 재고 확인·조정·차감·복구 |
| 페이먼트 | 8080 | 모의 결제 성공·실패 처리, 결과 저장·조회 |

MySQL은 쿠버네티스 내부에서 각 DB의 3306 포트를 사용한다. 메뉴·재고·복구 기록은 `cafe_menu`에, 주문별 결제 결과는 `cafe_payment`의 `payments`에 저장한다. 웹 화면과 서비스 API의 접속 포트는 모두 8080이다.

## 로컬 실행

Java 17이 설치된 상태에서 프로젝트 루트에서 실행한다.

```powershell
.\mvnw.cmd clean package
```

빌드에는 API 테스트가 포함된다. 앱 하나만 직접 확인하려면 아래 명령 중 하나를 실행한다. 메뉴는 [로컬 화면](http://localhost:8080/)으로, 페이먼트는 [결제 API](http://localhost:8080/api/payments)로 확인한다. 두 앱을 함께 확인할 때는 아래 쿠버네티스 배포 방법을 사용한다.

```powershell
java -jar .\menu-service\target\menu-service.jar
java -jar .\payment-service\target\payment-service.jar
```

## Docker 이미지와 쿠버네티스 배포

Docker Desktop의 Linux 엔진과 `docker-desktop` 쿠버네티스 클러스터를 켠 후, 프로젝트 루트에서 실행한다. 쿠버네티스 노드에서 아래 로컬 이미지를 볼 수 있어야 한다. 별도 클러스터에는 접근 가능한 레지스트리에 이미지를 올린 후 Deployment의 `image` 값을 해당 이미지 주소로 지정한다.

```powershell
docker build -f menu-service/Dockerfile -t menu-service:local .
docker build -f payment-service/Dockerfile -t payment-service:local .
foreach ($service in 'user-service', 'order-service', 'notification-service') {
    docker build -f order-and-go/Dockerfile --target $service -t "$($service):local" .
}
.\k8s\deploy-local.ps1
```

배포 스크립트가 `cafe-pickup` 네임스페이스를 준비하고, MySQL 다섯 개와 서비스 다섯 개, 웹 게이트웨이를 배포한다. 서비스마다 내부 MySQL 3306과 PVC를 사용한다. 기존 메뉴·결제 DB의 Secret과 PVC를 재사용한다. 유저·오더·알림은 기존 MySQL 스키마 파일로 테이블을 초기화한다. Windows의 MySQL 3306을 쓰는 로컬 실행과 쿠버네티스는 별도 DB에 저장한다.

Docker Desktop에서 배포가 끝나면 `LoadBalancer` 게이트웨이가 PC의 8080에서 요청을 받는다.

[고객 주문 화면](http://localhost:8080/) · [관리자 메뉴와 재고 관리](http://localhost:8080/pickup.html?view=menus) · [결제 기록 API](http://localhost:8080/api/payments)

메뉴가 비어 있으면 메뉴 관리 화면에서 등록한다. 고객 주문 화면에서 회원가입·로그인 후 정상 주문을 넣고 확정 알림을 확인한다. 장바구니의 발표용 결제 시연으로 실패 주문을 넣으면 재고가 복구된 뒤 주문 취소와 알림이 표시된다. 이 배포에는 모의 결제만 사용한다.

관리자 **메뉴·재고**에서 새 메뉴를 등록하거나 **판매 중지**할 수 있다. 쿠버네티스 게이트웨이에서는 열린 고객·관리 메뉴 화면이 서버의 변경 알림을 받아 자동으로 갱신된다. 알림 연결이 끊기면 열린 화면에서 5초마다 목록을 확인한다. 관리자 화면에서는 입력 중인 재고를 자동으로 덮어쓰지 않는다. 판매 중지한 메뉴와 기존 주문 및 재고 기록은 DB에 보존된다.

같은 네트워크에 있는 팀원은 배포한 PC의 IPv4 주소와 8080 포트를 사용한다. Windows 방화벽에서 해당 네트워크의 TCP 8080 연결이 허용되어 있어야 한다. 별도 클러스터에서 배포하는 경우 해당 클러스터의 로드밸런서가 할당한 외부 주소를 사용한다.

실습과 같은 NodePort 접속에는 `cafe-gateway-nodeport` 서비스를 사용한다. 이 Docker Desktop 환경에서는 [노드 포트 주문 화면](http://localhost:30080/)을 열 수 있다. 쿠버네티스 노드 주소에 직접 접속할 수 있는 환경에서는 `http://<노드 IP>:30080/`를 사용한다. 노드 포트 30080과 PC의 8080은 같은 게이트웨이 Pod의 8080으로 연결된다.

같은 태그로 이미지를 다시 빌드했으면 앱을 다시 띄운다.

```powershell
kubectl --context docker-desktop -n cafe-pickup rollout restart deployment/menu-service deployment/payment-service deployment/user-service deployment/order-service deployment/notification-service
```

## HeidiSQL에서 DB 확인

이 PC의 HeidiSQL에는 아래 다섯 세션을 등록했다. 각 로컬 포트는 해당 쿠버네티스 MySQL의 3306에 연결된다.

| HeidiSQL 세션 | 로컬 포트 | DB |
| --- | --- | --- |
| Cafe Pickup - Menu | 13306 | `cafe_menu` |
| Cafe Pickup - Payment | 13307 | `cafe_payment` |
| Cafe Pickup - User | 13308 | `orderandgo_user` |
| Cafe Pickup - Order | 13309 | `orderandgo_order` |
| Cafe Pickup - Notification | 13310 | `orderandgo_notification` |

Docker Desktop을 재시작해 연결이 끊겼다면 프로젝트 루트에서 `.\k8s\connect-heidisql.ps1`을 실행하고 HeidiSQL에서 저장된 세션을 다시 엽니다. 이 PC의 조회용 세션은 `heidi_reader` 계정을 사용합니다. 관리자 root 비밀번호는 DB별 Kubernetes Secret에 저장되며 변경하지 않습니다. 수동으로 연결할 때는 아래 명령을 각기 다른 PowerShell 창에서 실행합니다.

```powershell
kubectl --context docker-desktop -n cafe-pickup port-forward --address 127.0.0.1 svc/menu-db 13306:3306
kubectl --context docker-desktop -n cafe-pickup port-forward --address 127.0.0.1 svc/payment-db 13307:3306
kubectl --context docker-desktop -n cafe-pickup port-forward --address 127.0.0.1 svc/user-db 13308:3306
kubectl --context docker-desktop -n cafe-pickup port-forward --address 127.0.0.1 svc/order-db 13309:3306
kubectl --context docker-desktop -n cafe-pickup port-forward --address 127.0.0.1 svc/notification-db 13310:3306
```

## 오더 서비스 연동

오더 서비스가 재고 차감과 결제 호출을 순서대로 진행한다. 결제 상태가 `FAILED`이면 오더 서비스가 같은 주문 ID로 복구를 요청한다. 아래 URL은 같은 네임스페이스의 Pod에서 호출하는 기준이다. `orderId`는 소문자 영문·숫자·밑줄·하이픈 1~64자다.

| 순서 | 요청 | 본문 예시 | 응답 |
| --- | --- | --- | --- |
| 1 | `PUT http://menu-service:8080/api/stock/reservations/demo-001` | `{"items":[{"menuId":1,"quantity":2}]}` | `status`, 품목별 `unitPrice`, `totalAmount` |
| 2 | `POST http://payment-service:8080/api/payments` | `{"orderId":"demo-001","amount":8000,"simulate":"FAILURE"}` | `status`, `amount`, `failureReason`, `processedAt` |
| 3 | `POST http://menu-service:8080/api/stock/reservations/demo-001/release` | 없음 | `status: RELEASED` |

- `GET /api/menus`에서 판매 중인 메뉴와 현재 재고를 조회할 수 있다. 재고 요청이 `RESERVED`일 때 결제를 요청한다. 판매 중지 또는 수량 부족이면 `409`이며, 요청에 여러 메뉴가 있어도 차감한 수량은 모두 되돌아간다.
- 결제 금액은 재고 응답의 `totalAmount`를 그대로 사용한다. 금액 단위는 원이다. `simulate`를 생략하거나 `SUCCESS`로 보내면 성공한다. 모의 결제의 성공과 실패 모두 HTTP `200`이며 본문의 `SUCCEEDED` 또는 `FAILED`로 구분한다.
- 재고 차감이나 결제 기록이 저장된 경우 같은 주문 ID와 같은 내용으로 재요청하면 저장된 결과를 반환한다. 이미 차감했던 품목·수량이나 결제 금액을 바꾸면 `409`다. 복구 재요청은 재고를 한 번만 올린다.
- `GET /api/stock/reservations/{orderId}`와 `GET /api/payments/{orderId}`로 처리 결과를 확인할 수 있다. 재고 차감 기록을 복구하면 같은 주문 ID의 상태는 `RELEASED`로 유지된다.
- 다른 네임스페이스에서 연동할 때는 `menu-service.cafe-pickup`과 `payment-service.cafe-pickup`을 사용한다.
- 팀원 PC에서 연동할 때는 웹 게이트웨이의 `http://<내 PC의 IPv4 주소>:8080` 뒤에 같은 `/api/...` 경로를 붙인다.

### 주문 서비스 없이 시연하기

1. 메뉴 화면에서 가격 4,000원, 초기 재고 5개인 메뉴를 등록한다.
2. 사용한 적 없는 주문 ID로 2개를 차감한다. 재고 3개와 결제 금액 8,000원을 확인한다.
3. 새 PowerShell 창에서 아래 명령의 주문 ID를 실제 차감에 쓴 ID로 바꿔 실행한다. 결제 API가 `FAILED`를 반환하는지 확인한다.
4. 메뉴 화면에서 같은 주문 ID로 재고를 복구한다. 재고가 5개로 돌아오고 복구 버튼을 다시 눌러도 5개로 유지되는지 확인한다.
5. 새 주문 ID로 2개를 차감하고, 그 ID와 `simulate = 'SUCCESS'`로 결제를 요청한다. 결제 API가 `SUCCEEDED`를 반환하고 재고가 3개로 유지되는지 확인한다.

```powershell
$body = @{ orderId = 'demo-failure-01'; amount = 8000; simulate = 'FAILURE' } | ConvertTo-Json
Invoke-RestMethod 'http://localhost:8080/api/payments' -Method Post -ContentType 'application/json' -Body $body
```
