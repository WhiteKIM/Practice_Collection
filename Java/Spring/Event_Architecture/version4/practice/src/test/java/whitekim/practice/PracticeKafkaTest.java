package whitekim.practice;

import lombok.extern.slf4j.Slf4j;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.kafka.annotation.EnableKafka;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.modulith.core.ApplicationModules;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import whitekim.practice.common.config.AppConfig;
import whitekim.practice.common.event.OrderRequestPaymentEvent;
import whitekim.practice.common.event.PaymentFailedEvent;
import whitekim.practice.common.event.PaymentSuccessEvent;
import whitekim.practice.common.utils.IdempotencyKeyUtils;
import whitekim.practice.item.dto.request.RegisterItemForm;
import whitekim.practice.item.dto.response.RespItemInfo;
import whitekim.practice.item.service.ItemService;
import whitekim.practice.member.dto.request.JoinMember;
import whitekim.practice.member.service.MemberService;
import whitekim.practice.order.dto.request.ReqOrderInfo;
import whitekim.practice.order.dto.response.RespOrderInfo;
import whitekim.practice.order.event.listener.OrderEventListener;
import whitekim.practice.order.service.OrderService;
import whitekim.practice.order.type.OrderStatus;
import whitekim.practice.payment.dto.response.RespPaymentInfo;
import whitekim.practice.payment.event.listener.PaymentEventListener;
import whitekim.practice.payment.service.PaymentService;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;

@EnableKafka
@Slf4j
@SpringBootTest
@DirtiesContext(classMode =
        DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
@EmbeddedKafka(
        partitions = 3,
        topics = {
                "order-request-payment-event",
                "payment-success-event",
                "payment-failed-event"
        },
        bootstrapServersProperty = "spring.kafka.bootstrap-servers"
)
@ActiveProfiles("test")
class PracticeKafkaTest {
    @Autowired
    private ItemService itemService;
    @Autowired
    private OrderService orderService;
    @Autowired
    private MemberService memberService;
    @Autowired
    private PaymentService paymentService;
    @Autowired
    private AppConfig config;

    /* =========================== 이벤트 테스트용 ==============================*/

    @Autowired
    private KafkaTemplate<String, Object> kafkaTemplate;

    @MockitoSpyBean
    private PaymentEventListener paymentEventListener;

    @MockitoSpyBean
    private OrderEventListener orderEventListener;

    @BeforeEach
    void setUp() {
        config.changePaymentState(true);
    }

    // 모듈 범위 확인
    @Test
    void verifyModularity() {
        ApplicationModules.of(PracticeApplication.class)
                .verify();
    }

    // 성공 이벤트 발송
    @Test
    void sendSuccessPaymentMessage() {
        JoinMember joinMember = new JoinMember("test", "test@test.com");
        RegisterItemForm itemForm = new RegisterItemForm(1L, "사과", BigDecimal.valueOf(1000));

        Long memberId = memberService.joinMember(joinMember);
        Long itemId = itemService.registerItemInfo(itemForm);
        Long orderId = orderService.processOrder(new ReqOrderInfo(itemId, memberId, 1L));

        await()
                .atMost(Duration.ofSeconds(15))
                .untilAsserted(() -> {
                    List<RespPaymentInfo> payments =
                            paymentService.getAllPaymentInfo();

                    RespOrderInfo orderInfo = orderService.getOrderInfo(orderId);

                    assertThat(payments).hasSize(1);
                    assertThat(orderInfo.orderStatus()).isEqualTo(OrderStatus.APPROVED);

                    String key = IdempotencyKeyUtils.generateKey(orderId);
                    Long paymentId = orderService.getOrderInfo(orderId).paymentId();

                    log.info("[TEST] 주문 ID : {}, 결제 ID : {}, 결제금액 : {}", orderId, paymentId, BigDecimal.valueOf(1000).setScale(2));
                    log.info("[TEST] 카프카 key : {}", key);

                    verify(orderEventListener, timeout(30000))
                            .successPaymentProcess(new PaymentSuccessEvent(orderId, paymentId, BigDecimal.valueOf(1000).setScale(2)), key);
                });
    }

    // 실패 이벤트 발송
    @Test
    void sendFailedPaymentMessage() {
        config.changePaymentState(false);

        JoinMember joinMember = new JoinMember("test", "test@test.com");
        RegisterItemForm itemForm = new RegisterItemForm(1L, "사과", BigDecimal.valueOf(1000));

        Long memberId = memberService.joinMember(joinMember);
        Long itemId = itemService.registerItemInfo(itemForm);
        Long orderId = orderService.processOrder(new ReqOrderInfo(itemId, memberId, 1L));

        String key = IdempotencyKeyUtils.generateKey(orderId);
        verify(orderEventListener, timeout(30000))
                .failedPaymentProcess(new PaymentFailedEvent(orderId), key);

        await()
                .atMost(Duration.ofSeconds(15))
                .untilAsserted(() -> {
                    List<RespPaymentInfo> payments =
                            paymentService.getAllPaymentInfo();

                    RespOrderInfo orderInfo = orderService.getOrderInfo(orderId);

                    assertThat(payments).hasSize(0);
                    assertThat(orderInfo.orderStatus()).isEqualTo(OrderStatus.FAILED);
                });
    }

    // 중복 메시지 발송
    @Test
    void sendRequestDuplicatePaymentMessage() throws ExecutionException, InterruptedException, TimeoutException {
        JoinMember joinMember = new JoinMember("test", "test@test.com");
        RegisterItemForm itemForm = new RegisterItemForm(1L, "사과", BigDecimal.valueOf(1000));

        Long memberId = memberService.joinMember(joinMember);
        Long itemId = itemService.registerItemInfo(itemForm);
        Long orderId = orderService.processOrder(new ReqOrderInfo(itemId, memberId, 1L));
        String key = IdempotencyKeyUtils.generateKey(orderId);

        // 이번트 전송 확인
        verify(paymentEventListener, timeout(30000))
                .handleProcessPayment(new OrderRequestPaymentEvent(orderId, memberId, BigDecimal.valueOf(1000).setScale(2)), key);

        await()
                .atMost(Duration.ofSeconds(15))
                .untilAsserted(() -> {
                    List<RespPaymentInfo> payments =
                            paymentService.getAllPaymentInfo();

                    assertThat(payments).hasSize(1);
                });


        // 강제로 같은 메시지를 한번 더 전송
        // 주문요청 메시지 ID
        key = IdempotencyKeyUtils.generateKey(orderId);
       kafkaTemplate
               .send("order-request-payment-event", key, new OrderRequestPaymentEvent(orderId, memberId, BigDecimal.valueOf(1000).setScale(2)))
                    .get(10, TimeUnit.SECONDS);

        // 이벤트 중복전송 확인
        verify(paymentEventListener, timeout(30000).times(2))
                .handleProcessPayment(new OrderRequestPaymentEvent(orderId, memberId, BigDecimal.valueOf(1000).setScale(2)), key);

        await()
                .atMost(Duration.ofSeconds(15))
                .untilAsserted(() -> {
                    List<RespPaymentInfo> payments =
                            paymentService.getAllPaymentInfo();

                    int totalPayAmount = payments.stream()
                            .mapToInt(p -> p.chargePrice().intValue())
                            .sum();

                    assertThat(payments).hasSize(1);
                    assertThat(totalPayAmount).isEqualTo(1000);
                });
    }

    // 결제성공 이벤트 중복 발송
    @Test
    void sendDuplicatePaymentSuccessMessage() throws ExecutionException, InterruptedException, TimeoutException {
        JoinMember joinMember = new JoinMember("test", "test@test.com");
        RegisterItemForm itemForm = new RegisterItemForm(1L, "사과", BigDecimal.valueOf(1000));

        Long memberId = memberService.joinMember(joinMember);
        Long itemId = itemService.registerItemInfo(itemForm);
        Long orderId = orderService.processOrder(new ReqOrderInfo(itemId, memberId, 1L));

        await()
                .atMost(Duration.ofSeconds(15))
                .untilAsserted(() -> {
                    RespOrderInfo orderInfo = orderService.getOrderInfo(orderId);

                    assertThat(orderInfo.orderStatus()).isEqualTo(OrderStatus.APPROVED);
                    List<RespPaymentInfo> payments =
                            paymentService.getAllPaymentInfo();

                    int totalPayAmount = payments.stream()
                            .mapToInt(p -> p.chargePrice().intValue())
                            .sum();

                    assertThat(payments).hasSize(1);
                    assertThat(totalPayAmount).isEqualTo(1000);
                    RespItemInfo itemInfo = itemService.getItemInfo(orderInfo.itemId());
                    assertThat(itemInfo.itemStock()).isEqualTo(0);
                });

        String key = IdempotencyKeyUtils.generateKey(orderId);
        Long paymentId = orderService.getOrderInfo(orderId).paymentId();

        verify(orderEventListener, timeout(30000))
                .successPaymentProcess(new PaymentSuccessEvent(orderId, paymentId, BigDecimal.valueOf(1000).setScale(2)), key);

        // 강제로 같은 메시지를 한번 더 전송
        // 결제성공 메시지 발송
        key = IdempotencyKeyUtils.generateKey(orderId);
        kafkaTemplate
                .send("payment-success-event", key, new PaymentSuccessEvent(orderId, paymentId, BigDecimal.valueOf(1000).setScale(2)))
                        .get(10, TimeUnit.SECONDS);

        verify(orderEventListener, timeout(30000).times(2))
                .successPaymentProcess(new PaymentSuccessEvent(orderId, paymentId, BigDecimal.valueOf(1000).setScale(2)), key);

        await()
                .atMost(Duration.ofSeconds(30))
                .untilAsserted(() -> {
                    RespOrderInfo orderInfo = orderService.getOrderInfo(orderId);
                    List<RespPaymentInfo> payments =
                            paymentService.getAllPaymentInfo();

                    int totalPayAmount = payments.stream()
                            .mapToInt(p -> p.chargePrice().intValue())
                            .sum();

                    assertThat(orderInfo.orderStatus()).isEqualTo(OrderStatus.APPROVED);
                    assertThat(totalPayAmount).isEqualTo(1000);
                    assertThat(payments).hasSize(1);
                    
                    // 추가검증
                    // #1. 아이템 재고에 대해 중복으로 처리하는지 확인 필요
                    RespItemInfo itemInfo = itemService.getItemInfo(orderInfo.itemId());
                    assertThat(itemInfo.itemStock()).isEqualTo(0);
                });
    }

    // 결제 실패 이벤트 중복 발송
    @Test
    void sendDuplicateFailedPaymentMessage() throws ExecutionException, InterruptedException, TimeoutException {
        config.changePaymentState(false);

        JoinMember joinMember = new JoinMember("test", "test@test.com");
        RegisterItemForm itemForm = new RegisterItemForm(1L, "사과", BigDecimal.valueOf(1000));

        Long memberId = memberService.joinMember(joinMember);
        Long itemId = itemService.registerItemInfo(itemForm);
        Long orderId = orderService.processOrder(new ReqOrderInfo(itemId, memberId, 1L));
        String key = IdempotencyKeyUtils.generateKey(orderId);

        // 이벤트 전달 확인
        verify(orderEventListener, timeout(30000))
                .failedPaymentProcess(new PaymentFailedEvent(orderId), key);

        await()
                .atMost(Duration.ofSeconds(15))
                .untilAsserted(() -> {
                    RespOrderInfo orderInfo = orderService.getOrderInfo(orderId);

                    assertThat(orderInfo.orderStatus()).isEqualTo(OrderStatus.FAILED);
                    List<RespPaymentInfo> payments =
                            paymentService.getAllPaymentInfo();

                    assertThat(payments).hasSize(0);
                    RespItemInfo itemInfo = itemService.getItemInfo(orderInfo.itemId());
                    assertThat(itemInfo.itemStock()).isEqualTo(1);
                });

        // 강제로 같은 메시지를 한번 더 전송
        // 결제 실패 메시지 발송
        key = IdempotencyKeyUtils.generateKey(orderId);
        kafkaTemplate
                .send("payment-failed-event", key, new PaymentFailedEvent(orderId))
                        .get(10, TimeUnit.SECONDS);

        // 이벤트 전달 확인
        verify(orderEventListener, timeout(30000).times(2))
                .failedPaymentProcess(new PaymentFailedEvent(orderId), key);

        await()
                .atMost(Duration.ofSeconds(30))
                .untilAsserted(() -> {
                    RespOrderInfo orderInfo = orderService.getOrderInfo(orderId);

                    List<RespPaymentInfo> payments =
                            paymentService.getAllPaymentInfo();

                    assertThat(orderInfo.orderStatus()).isEqualTo(OrderStatus.FAILED);
                    assertThat(payments).hasSize(0);

                    // 추가 검증
                    // #1. 아이템 재고 중복으로 롤백 시도하는지 확인
                    RespItemInfo itemInfo = itemService.getItemInfo(orderInfo.itemId());
                    assertThat(itemInfo.itemStock()).isEqualTo(1);
                });
    }

    // 결제 실패 후 성공 이벤트 발송
    @Test
    void sendFailToSuccessPaymentMessage() throws ExecutionException, InterruptedException, TimeoutException {
        config.changePaymentState(false);

        JoinMember joinMember = new JoinMember("test", "test@test.com");
        RegisterItemForm itemForm = new RegisterItemForm(1L, "사과", BigDecimal.valueOf(1000));

        Long memberId = memberService.joinMember(joinMember);
        Long itemId = itemService.registerItemInfo(itemForm);

        Long orderId = orderService.processOrder(new ReqOrderInfo(itemId, memberId, 1L));

        // 이벤트 전달 확인
        // 결제 실패
        String key = IdempotencyKeyUtils.generateKey(orderId);
        verify(orderEventListener, timeout(30000))
                .failedPaymentProcess(new PaymentFailedEvent(orderId), key);

        await()
                .atMost(Duration.ofSeconds(15))
                .untilAsserted(() -> {
                    RespOrderInfo orderInfo = orderService.getOrderInfo(orderId);

                    assertThat(orderInfo.orderStatus()).isEqualTo(OrderStatus.FAILED);
                    List<RespPaymentInfo> payments =
                            paymentService.getAllPaymentInfo();

                    assertThat(payments).hasSize(0);
                });
        
        // 주문 재시도
        // 주문 결제요청 메시지 전송
        config.changePaymentState(true);
        key = IdempotencyKeyUtils.generateKey(orderId);
        kafkaTemplate
                .send("order-request-payment-event", key, new OrderRequestPaymentEvent(orderId, memberId, BigDecimal.valueOf(1000).setScale(2)))
                        .get(10, TimeUnit.SECONDS);

        log.info("[TEST] 주문 ID : {}, 주문자 ID : {}, 결제금액 : {}", orderId, memberId, BigDecimal.valueOf(1000).setScale(2));
        log.info("[TEST] 카프카 key : {}", key);

        // 결제요청 이벤트 발행
        // 이벤트 전달 확인
        verify(paymentEventListener, timeout(30000).times(2))
                .handleProcessPayment(new OrderRequestPaymentEvent(orderId, memberId, BigDecimal.valueOf(1000).setScale(2)), key);
        await()
                .atMost(Duration.ofSeconds(30))
                .untilAsserted(() -> {
                    RespOrderInfo orderInfo = orderService.getOrderInfo(orderId);

                    List<RespPaymentInfo> payments =
                            paymentService.getAllPaymentInfo();

                    assertThat(orderInfo.orderStatus()).isEqualTo(OrderStatus.PENDING_RESOLUTION);
                    assertThat(payments).hasSize(1);

                    // 결제 성공 이벤트 확인
                    Long paymentId = orderService.getOrderInfo(orderId).paymentId();
                    String key1 = IdempotencyKeyUtils.generateKey(orderId);

                    log.info("[TEST] 주문 ID : {}, 결제 ID : {}, 결제금액 : {}", orderId, paymentId, BigDecimal.valueOf(1000).setScale(2));
                    log.info("[TEST] 카프카 key : {}", key1);

                    verify(orderEventListener, timeout(30000))
                            .successPaymentProcess(new PaymentSuccessEvent(orderId, paymentId, BigDecimal.valueOf(1000).setScale(2)), key1);
                    
                });
    }

    // 결제 실패 후 성공 이벤트 발송
    // 아이템 재고확보 실패
    @Test
    void sendFailToSuccessPaymentMessageButItemStockIsEmpty() throws ExecutionException, InterruptedException, TimeoutException {
        config.changePaymentState(false);

        JoinMember joinMember = new JoinMember("test", "test@test.com");
        RegisterItemForm itemForm = new RegisterItemForm(1L, "사과", BigDecimal.valueOf(1000));

        Long memberId = memberService.joinMember(joinMember);
        Long itemId = itemService.registerItemInfo(itemForm);

        Long orderId = orderService.processOrder(new ReqOrderInfo(itemId, memberId, 1L));

        // 이벤트 전달 확인
        // 결제 실패
        String key = IdempotencyKeyUtils.generateKey(orderId);
        verify(orderEventListener, timeout(30000))
                .failedPaymentProcess(new PaymentFailedEvent(orderId), key);

        await()
                .atMost(Duration.ofSeconds(15))
                .untilAsserted(() -> {
                    RespOrderInfo orderInfo = orderService.getOrderInfo(orderId);

                    assertThat(orderInfo.orderStatus()).isEqualTo(OrderStatus.FAILED);
                    List<RespPaymentInfo> payments =
                            paymentService.getAllPaymentInfo();

                    assertThat(payments).hasSize(0);
                });

        // 재고 삭제
        itemService.purchase(itemId, 1L);

        // 주문 재시도
        // 주문 결제요청 메시지 전송
        config.changePaymentState(true);
        key = IdempotencyKeyUtils.generateKey(orderId);
        kafkaTemplate
                .send("order-request-payment-event", key, new OrderRequestPaymentEvent(orderId, memberId, BigDecimal.valueOf(1000).setScale(2)))
                .get(10, TimeUnit.SECONDS);

        log.info("[TEST] 주문 ID : {}, 주문자 ID : {}, 결제금액 : {}", orderId, memberId, BigDecimal.valueOf(1000).setScale(2));
        log.info("[TEST] 카프카 key : {}", key);

        // 결제요청 이벤트 발행
        // 이벤트 전달 확인
        verify(paymentEventListener, timeout(30000).times(2))
                .handleProcessPayment(new OrderRequestPaymentEvent(orderId, memberId, BigDecimal.valueOf(1000).setScale(2)), key);
        await()
                .atMost(Duration.ofSeconds(30))
                .untilAsserted(() -> {
                    RespOrderInfo orderInfo = orderService.getOrderInfo(orderId);

                    List<RespPaymentInfo> payments =
                            paymentService.getAllPaymentInfo();

                    assertThat(orderInfo.orderStatus()).isEqualTo(OrderStatus.STOCK_RESERVATION_FAILED);
                    assertThat(payments).hasSize(1);

                    // 결제 성공 이벤트 확인
                    Long paymentId = orderService.getOrderInfo(orderId).paymentId();
                    String key1 = IdempotencyKeyUtils.generateKey(orderId);

                    log.info("[TEST] 주문 ID : {}, 결제 ID : {}, 결제금액 : {}", orderId, paymentId, BigDecimal.valueOf(1000).setScale(2));
                    log.info("[TEST] 카프카 key : {}", key1);

                    verify(orderEventListener, timeout(30000))
                            .successPaymentProcess(new PaymentSuccessEvent(orderId, paymentId, BigDecimal.valueOf(1000).setScale(2)), key1);

                });
    }

    // 결제성공 후 실패 이벤트 발송
    @Test
    void sendPaymentSuccessToFailMessage() throws ExecutionException, InterruptedException, TimeoutException {
        JoinMember joinMember = new JoinMember("test", "test@test.com");
        RegisterItemForm itemForm = new RegisterItemForm(1L, "사과", BigDecimal.valueOf(1000));

        Long memberId = memberService.joinMember(joinMember);
        Long itemId = itemService.registerItemInfo(itemForm);
        Long orderId = orderService.processOrder(new ReqOrderInfo(itemId, memberId, 1L));

        await()
                .atMost(Duration.ofSeconds(15))
                .untilAsserted(() -> {
                    RespOrderInfo orderInfo = orderService.getOrderInfo(orderId);

                    assertThat(orderInfo.orderStatus()).isEqualTo(OrderStatus.APPROVED);
                    List<RespPaymentInfo> payments =
                            paymentService.getAllPaymentInfo();

                    int totalPayAmount = payments.stream()
                            .mapToInt(p -> p.chargePrice().intValue())
                            .sum();

                    assertThat(payments).hasSize(1);
                    assertThat(totalPayAmount).isEqualTo(1000);
                    RespItemInfo itemInfo = itemService.getItemInfo(orderInfo.itemId());
                    assertThat(itemInfo.itemStock()).isEqualTo(0);
                });

        String key = IdempotencyKeyUtils.generateKey(orderId);
        Long paymentId = orderService.getOrderInfo(orderId).paymentId();

        verify(orderEventListener, timeout(30000))
                .successPaymentProcess(new PaymentSuccessEvent(orderId, paymentId, BigDecimal.valueOf(1000).setScale(2)), key);

        // 강제로 같은 메시지를 한번 더 전송
        // 결제실패 메시지 발송
        key = IdempotencyKeyUtils.generateKey(orderId);
        kafkaTemplate
                .send("payment-failed-event", key, new PaymentFailedEvent(orderId))
                .get(10, TimeUnit.SECONDS);

        verify(orderEventListener, timeout(30000))
                .failedPaymentProcess(new PaymentFailedEvent(orderId), key);

        // 이전 결제성공에 따라 실패결과가 반영되어선 안된다.
        await()
                .atMost(Duration.ofSeconds(30))
                .untilAsserted(() -> {
                    RespOrderInfo orderInfo = orderService.getOrderInfo(orderId);
                    List<RespPaymentInfo> payments =
                            paymentService.getAllPaymentInfo();

                    int totalPayAmount = payments.stream()
                            .mapToInt(p -> p.chargePrice().intValue())
                            .sum();

                    assertThat(orderInfo.orderStatus()).isEqualTo(OrderStatus.APPROVED);
                    assertThat(totalPayAmount).isEqualTo(1000);
                    assertThat(payments).hasSize(1);

                    // 추가검증
                    // #1. 아이템 재고에 대해 중복으로 처리하는지 확인 필요
                    RespItemInfo itemInfo = itemService.getItemInfo(orderInfo.itemId());
                    assertThat(itemInfo.itemStock()).isEqualTo(0);
                });
    }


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

    // T1	정상 주문 생성	Order와 Outbox가 함께 저장 - 4-1
    void createOrderSuccess_T1() {

    }


    // T2	주문 트랜잭션 롤백	Order와 Outbox 모두 미반영 - 4-1
    void rollbackOrderAndOutbox_T1() {

    }
}
