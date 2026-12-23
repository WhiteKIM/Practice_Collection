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
### 1. SET
- 현재 시스템에서는 컨슈머로 전달된 이벤트 키를 Set 자료구조를 이용해서 관리하는 간단한 구조
- 구현이 쉽고 이해하기는 쉽지만 아래와 같은 문제 상황이 발생할 수 있음

1. 휘발성 데이터
    - SET에 저장된 데이터는 인스턴스가 실행 중일 쌓이다가 오류 등으로 인하여 재시작이 되는 순간 이전에 쌓인 데이터는 증발함
    - 증발된 데이터로 인해 이전에 처리되었던 이벤트지만 재전송되었을 시 이를 판별하지 못해 중복으로 처리될 수 있음
2. 다중인스턴스 시 처리 및 결과 관리
    - 현재는 하나의 인스턴스에서 실행하고 관리되므로 이상이 없지만 다중 환경에서는 문제 발생가능성이 커짐
    - 각 이벤트 관리 SET는 각각의 인스턴스의 로컬 메모리에서 관리하고 서로 결과를 공유하지 않음
      - A라는 클라이언트가 1번 인스턴스에서 계속 작업을 하다가 만약 1번 인스턴스의 부하로 로드 밸런서가 2번 인스턴스로 요청을 전달한다면
      - 2번은 1번에서 처리되었던 이벤트 내역을 알지 못하기에 1번에서 처리가 끝난 요청이라도 2번에서는 신규로 보고 중복으로 처리함
      - 이는 1 -> 2, 2 -> 1번으로 넘어가는 모든 경우에 발생하고 결국 각 동작이 독립적이여야 한다는 제약을 지키지 못함
3. DB 내 데이터와의 불일치
   - 이벤트를 발행하고 로직을 수행하는 도중, 오류로 인해 롤백이 발생하는 상황을 가정
   - 데이터 작업은 이전 상태로 롤백되지만, 이벤트 처리 키는 SET에 들어가는 상황 발생
   - 대략적인 상황을 아래와 같이 구성
```TEXT
ORDER 생성 성공 -> 결제 요청 생성 후 추가 작업 -> 이벤트 리스너에서 정상 처리 -> 추가 작업 중 오류 발생
     -> 데이터 롤백 후 결제 재시도 ->  결제 재시도에 대해서 차단 
     -> 결제 처리 수행는 수행 -> 주문 정보가 존재하지 않는 결제 정보 생성
``` 

## 대안
- 현재 발생 중인 문제의 원인은 결국 이벤트와 DB 작업 간 동작의 차이로 비즈니스 작업에 중복이 발생할 수 있다는 점
- 결국 두 방식을 하나로 묶어서 둘 중 하나의 작업이라도 실패하면 다음 또는 이전 작업도 원복되어 중복이 발생하지 않도록 보장해야 함
### DB 기반 동작
- 이벤트 정보를 기반으로 한 테이블을 설계하여 이벤트 정보를 저장하고 비즈니스 작업과 하나의 트랜잭션으로 묶어서 처리
- DB 자체적으로 원자성을 제공하고 제약 조건 등을 통한 일관성 역시 제공할 수 있음
- 만약 이벤트 발행이 실패하더라도 DB 내 데이터에 정보가 남아있으므로 이를 기반으로 재발행을 시도할 수 있음
- 이벤트 발행 시점은 커밋이 된 이후에 발행하면 이벤트 발행이 성공했지만 비즈니스 작업만 실패하는 경우는 막을 수 있음

-----------------------------------------------------------------------------------------

### Kafka Consumer Group / Partition / Offset 실험

**1. Consumer Group**

- 환경: Partition 3개, Consumer 2개
- 실험: 동일한 Consumer Group으로 구독 후 메시지 발행
- 결론: 동일 그룹의 Consumer는 파티션을 분담하여 메시지를 소비한다.
- 0, 1은 Consumer-27, 2는 Consumer-37이 소비

**2. Partition**

- 환경: Partition 3개, Key는 orderId
- 실험: 동일한 주문 ID로 여러 메시지 전송
- 결론: 동일한 Key는 동일 토픽의 동일 파티션으로 배치되어 파티션 내 순서를 유지할 수 있다.
- 100 : 0번 파티션 배치, 101 : 2번 파티션 배치, 102 : 0벚 파티션 배치

**3. Offset**

- 환경: Consumer Group `offset-lab`
- 실험: Consumer 종료 후 메시지 추가 발행 및 재실행
- 관찰 결과:
   - 중단 직후 LAG: 0
   - 메시지 추가 후 LAG: 5
   - Consumer 재실행 후 LAG: 5 -> 0
- 결론: Consumer Group의 커밋된 Offset을 기준으로 미처리 메시지를 확인하고 재개할 수 있다.

**4. 실험을 통해 확인한 한계**
- Partition 간 처리 순서는 보장되지 않는다.
- Offset 커밋과 DB 트랜잭션 성공은 별개의 문제다.
- Consumer Group의 재할당 과정에서 처리 지연이 발생할 수 있다.