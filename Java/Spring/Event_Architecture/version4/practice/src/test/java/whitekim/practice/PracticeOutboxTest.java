package whitekim.practice;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;
import whitekim.practice.common.config.AppConfig;
import whitekim.practice.common.event.OrderRequestPaymentEvent;
import whitekim.practice.common.utils.IdempotencyKeyUtils;
import whitekim.practice.item.dto.request.RegisterItemForm;
import whitekim.practice.item.dto.response.RespItemInfo;
import whitekim.practice.item.service.ItemService;
import whitekim.practice.member.dto.request.JoinMember;
import whitekim.practice.member.service.MemberService;
import whitekim.practice.order.dto.request.ReqOrderInfo;
import whitekim.practice.order.dto.response.RespOrderInfo;
import whitekim.practice.order.service.OrderService;
import whitekim.practice.order.type.OrderStatus;
import whitekim.practice.outbox.dto.request.ReqOutboxEventInfo;
import whitekim.practice.outbox.dto.response.ResOutboxEventInfo;
import whitekim.practice.outbox.service.OutboxService;
import whitekim.practice.payment.dto.request.ChargePaymentInfo;
import whitekim.practice.payment.dto.response.RespPaymentInfo;
import whitekim.practice.payment.service.PaymentService;
import whitekim.practice.payment.type.PaymentStatus;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@DirtiesContext(classMode =
        DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
public class PracticeOutboxTest {
    @Autowired
    private OrderService orderService;        // 주문

    @Autowired
    private PaymentService paymentService;    // 결제

    @Autowired
    private OutboxService outboxService;      // 아웃박스 이벤트

    @Autowired
    private ItemService itemService;

    @Autowired
    private MemberService memberService;

    @Autowired
    private AppConfig config;

    @Autowired
    private ObjectMapper om;

    @Autowired
    private TransactionTemplate transactionTemplate;

    /* ================================= Practice 4 ============================================================================ */
    /**
     * 번호	테스트 시나리오	반드시 확인할 결과
     * T1	정상 주문 생성	Order와 Outbox가 함께 저장 - 4-1
     * T2	주문 트랜잭션 롤백	Order와 Outbox 모두 미반영 - 4-1
     * T3	Kafka 브로커 발행 실패	Outbox 유지, 발행 완료로 표시되지 않음 - 4-2
     * T4	발행 실패 후 재시도	재발행 성공 후 최종 업무 처리 완료 - 4-2
     * T5	동일 이벤트 중복 수신	비즈니스 작업 1회만 반영 - 4-3
     * T6	애플리케이션 재시작 후 재수신	기존 처리 이력에 의해 중복 처리 방지 - 4-3
     * T7	동일 이벤트 동시 처리	DB 동시성 충돌에도 결과 1건만 반영 - 4-3
     * T8	Consumer 처리 중 DB 오류	비즈니스 변경과 멱등성 완료 기록 모두 롤백 - 4-3
     * 이전 3단계 + T1 ~ T8 정상 처리 => 4-4
     */

    @BeforeEach
    void setUp() {
        config.changePaymentState(true);
    }

    // T1	정상 주문 생성	Order와 Outbox가 함께 저장 - 4-1
    @Test
    void createOrderSuccess_T1() {
        JoinMember joinMember = new JoinMember("test", "test@test.com");
        RegisterItemForm itemForm = new RegisterItemForm(1L, "사과", BigDecimal.valueOf(1000));

        Long memberId = memberService.joinMember(joinMember);
        Long itemId = itemService.registerItemInfo(itemForm);
        Long orderId = orderService.processOrder(new ReqOrderInfo(itemId, memberId, 1L));

        // 결제 생성
        paymentService.chargePayment(new ChargePaymentInfo(BigDecimal.valueOf(1000), memberId, orderId));

        // 주문 및 결제요청 이벤트 생성 여부 확인
        List<ResOutboxEventInfo> requestPaymentEvent  =
                outboxService.getEventListbyName("order-request-payment-event");

        List<ResOutboxEventInfo> paymentSuccessEvent  =
                outboxService.getEventListbyName("payment-success-event");

        RespOrderInfo orderInfo = orderService.getOrderInfo(orderId);

        assertThat(requestPaymentEvent.size()).isEqualTo(1);
        assertThat(paymentSuccessEvent.size()).isEqualTo(1);

        assertThat(orderInfo.orderStatus()).isEqualTo(OrderStatus.WAITING);

        RespPaymentInfo paymentInfo = paymentService.getAllPaymentInfo().getFirst();
        assertThat(paymentInfo.idempotentKey()).isEqualTo(IdempotencyKeyUtils.generateKey(orderId));
        assertThat(paymentInfo.status()).isEqualTo(PaymentStatus.CONFIRM);
    }


    // T2	주문 트랜잭션 롤백	Order와 Outbox 모두 미반영 - 4-1
    @Test
    void rollbackOrderAndOutbox_T2_1() {
        JoinMember joinMember = new JoinMember("test", "test@test.com");
        RegisterItemForm itemForm = new RegisterItemForm(1L, "사과", BigDecimal.valueOf(1000));

        Long memberId = memberService.joinMember(joinMember);
        Long itemId = itemService.registerItemInfo(itemForm);

        assertThatThrownBy(() -> {
           transactionTemplate.execute(status -> {
               // 주문 요청
               orderService.processOrder(new ReqOrderInfo(itemId, memberId, 1L));

               // 재고 확인
               RespItemInfo itemInfo = itemService.getItemInfo(itemId);
               assertThat(itemInfo.itemStock()).isEqualTo(0L);

               // 이벤트 발행여부 확인
               List<ResOutboxEventInfo> requestPaymentEvent =
                       outboxService.getEventListbyName("order-request-payment-event");

               assertThat(requestPaymentEvent.size()).isEqualTo(1);

               // 주문 생성 확인
               List<RespOrderInfo> allOrderInfo = orderService.getAllOrderInfo();
               assertThat(allOrderInfo.size()).isEqualTo(1L);

               // 강제 예와 발생
               throw new RuntimeException();
           });
        }).isInstanceOf(RuntimeException.class);

        // 재고롤백 확인
        RespItemInfo itemInfo = itemService.getItemInfo(itemId);

        assertThat(itemInfo.itemStock()).isEqualTo(1L);

        // 주문 및 결제요청 이벤트 생성 여부 확인
        List<ResOutboxEventInfo> requestPaymentEvent  =
                outboxService.getEventListbyName("order-request-payment-event");

        List<ResOutboxEventInfo> paymentSuccessEvent =
                outboxService.getEventListbyName("payment-success-event");
        List<ResOutboxEventInfo> paymentFailedEvent =
                outboxService.getEventListbyName("payment-failed-event");

        List<RespPaymentInfo> paymentInfo = paymentService.getAllPaymentInfo();

        assertThat(requestPaymentEvent.size()).isEqualTo(0);
        assertThat(paymentSuccessEvent.size()).isEqualTo(0);
        assertThat(paymentFailedEvent.size()).isEqualTo(0);
        assertThat(orderService.getAllOrderInfo().size()).isEqualTo(0);
        assertThat(paymentInfo.size()).isEqualTo(0);
    }

    // 주문 도중 상태 변경으로 결제 실패처리
    @Test
    void failedToPaymentProcess_T2_1() {
        JoinMember joinMember = new JoinMember("test", "test@test.com");
        RegisterItemForm itemForm = new RegisterItemForm(1L, "사과", BigDecimal.valueOf(1000));

        Long memberId = memberService.joinMember(joinMember);
        Long itemId = itemService.registerItemInfo(itemForm);
        Long orderId = orderService.processOrder(new ReqOrderInfo(itemId, memberId, 1L));

        config.changePaymentState(false);

        paymentService.chargePayment(new ChargePaymentInfo(BigDecimal.valueOf(1000L), memberId, orderId));

        // 주문 및 결제요청 이벤트 생성 여부 확인
        List<ResOutboxEventInfo> requestPaymentEvent  =
                outboxService.getEventListbyName("order-request-payment-event");

        assertThat(requestPaymentEvent.size()).isEqualTo(1);

        // 결제정보 생성
        List<RespPaymentInfo> paymentInfo = paymentService.getAllPaymentInfo();
        RespPaymentInfo respPaymentInfo = paymentInfo.getFirst();

        // 결제 실패여부 확인
        assertThat(respPaymentInfo.status()).isEqualTo(PaymentStatus.FAILED);

        List<ResOutboxEventInfo> paymentFailedEvent =
                outboxService.getEventListbyName("payment-failed-event");
        assertThat(paymentFailedEvent.size()).isEqualTo(1L);
    }

    // T2-2 아웃박스를 직접 호출
    @Test
    void callCreateEventNotInOtherTransaction() {
        JoinMember joinMember = new JoinMember("test", "test@test.com");
        RegisterItemForm itemForm = new RegisterItemForm(1L, "사과", BigDecimal.valueOf(1000));

        Long memberId = memberService.joinMember(joinMember);
        Long itemId = itemService.registerItemInfo(itemForm);
        Long orderId = orderService.processOrder(new ReqOrderInfo(itemId, memberId, 1L));

        // 메시지 키 생성
        String key = IdempotencyKeyUtils.generateKey(orderId);
        OrderRequestPaymentEvent requestPaymentEvent = new OrderRequestPaymentEvent(orderId,memberId, BigDecimal.valueOf(1000));

        // 이벤트 저장
        assertThatThrownBy(() -> outboxService.saveEvent(new ReqOutboxEventInfo(key, "order-request-payment-event", om.writeValueAsString(requestPaymentEvent))))
                .isInstanceOf(IllegalTransactionStateException.class);
    }
}
