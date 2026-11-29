# 주문 처리 로직
사용자 -> 아이템 선택 -> 주문 생성 -> 결제 처리 -> 결제 성공 -> 주문상태 : 성공 <br/>
&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;L 결제 처리 실패 -> 주문 상태 : 실패 및 재고 롤백

# 이벤트 목록
1. 결제 요청
```text
- 발생 시점: 주문에 대한 결제를 요청하는 경우
- 포함 데이터: purchasePrice(구매금액), orderId(주문 ID), memberID(사용자 ID)
- 발행 주체: OrderService
- 소비 주체: PaymentEventListener -> PaymentService
- 이벤트로 분리한 이유: 결제 처리와 주문 정보 생성에 대한 기능을 분리하기 위함
```
-----
2. 결제 성공
```text
- 발생 시점: 결제 처리 완료
- 포함 데이터: orderId(주문 ID), paymentId(결제Id), chargeAmount(청구금액)
- 발행 주체: PaymentService
- 소비 주체: OrderEventListener
- 이벤트로 분리한 이유: 결제 성공에 따른 주문정보 내 상태 변경 및 결제정보 반영을 수행
```
-----
3. 결제 실패
```text
- 발생 시점: 결제 처리 실패
- 포함 데이터: orderId(주문 ID)
- 발행 주체: PaymentService
- 소비 주체: OrderEventListener
- 이벤트로 분리한 이유: 결제 실패에 따른 주문정보 수정 및 주문 처리 수행을 위함
```
## API
1. MemberExistApi
```text
소유자 : Member
분리 사유 : 멤버 조회, 회원가입 등의 기능은 다른 모듈에서 알 필요가 없는 기능으로 멤버 여부만 주문에서 사용하기 때문
```
---
2. ItemPurchaseApi
```text
소유자 : Item
분리 사유 : 물품 등록, 전체 조회 기능은 다른 모듈에서 사용하지 않고 롤백 기능과도 명시적인 구분을 위해 분리
```
---
3. ItemRollbackApi
```text
소유자 : Item
분리 사유 : 물품 등록, 전체 조회 기능은 다른 모듈에서 사용하지 않고 구매 전 재고확보 기능과도 명시적인 구분을 위해 분리
```
3. ItemGetApi
```text
소유자 : Item
분리 사유 : 물품 조회 기능 외에 다른 기능에 대한 접근을 제한하고 해당 기능이 조회만 담당하는 것을 명시하기 위한 분리
```

## Event
1. OrderRequestPaymentEvent
```text
- 소유자 : Order
- 소비자 : Payment
```
-----
2. PaymentSuccessEvent
```text
- 소유자 : Payment
- 소비자 : Order
```
-----
3. PaymentFailedEvent
```text
- 소유자 : Payment
- 소비자 : Order
```

- 현재 패키지 구조에서는 소유자 별로 분리 시 순환사이클이 발생하여 분리 후 소유자 소비자 명시
- 해당 common.event 패키지는 공통 이벤트를 위한 패키지가 아닌 순환 사이클이 발생하여 부득이한 경우에만 사용해야하며, 소유자와 소비자가 누구인지 명시해야 함

# 이벤트 발행 
## 한계점
- 현재 방식은 DB내 연산과 이벤트 발행이 서로 분리되어 있어 처리 결과가 기대와 다를 수 있음
  - 만약 DB내 연산은 정상적으로 수행되었지만 이벤트는 발행 정인 경우, 신규로 추가 이벤트 발행 시 연산 중복 가능성
  - DB 내 데이터는 없지만 이벤트 처리가 완료되어 시스템에 정상적으로 처리되었다는 잘못된 응답을 줄 가능성
## 대안
1. 이벤트 발행과 연산을 하나의 트랜잭션으로 처
    - 이벤트 발행을 연산과 동일한 데이터베이스 내 테이블에 저장하고 컨슈머가 이를 읽도록 처리
2. 이벤트 처리 여부 확인 후 연산 진행
    - 이벤트 키가 실제로 발행되어 접수되었는 지 확인 후 DB 연산 수행

# 이벤트 처리검증
```java
public class OrderEventListener {
    private final OrderService orderService;
    private final Set<String> keySet = ConcurrentHashMap.newKeySet();
}
```
## 한계점
- 위의 코드에서 보이는 것처럼 컨슈머로 전달된 이벤트 내역을 Set 형태로 기록
- 해당 방식은 서비스가 재기동 됨에 따라 매번 초기화되지만 kafka는 서비스가 재기동에 따라 초기화되지 않음
  - kafka는 이벤트를 받아서 처리했다고 나오지만 만약 애플리케이션 내 문제로 재기동된다면 Set에는 이벤트가 기록되지 않음
  - 처리된 이벤트가 다시 들어왔을 땐 실제론 이미 처리된 이벤트이지만 애플리케이션은 신규 이벤트로 오인 처리하는 경우 발생