package whitekim.practice.payment.event.listener;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.KafkaHeaders;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;
import whitekim.practice.common.event.PaymentFailedEvent;
import whitekim.practice.common.event.PaymentSuccessEvent;
import whitekim.practice.order.dto.response.RespOrderInfo;
import whitekim.practice.order.service.OrderService;
import whitekim.practice.order.type.OrderStatus;
import whitekim.practice.outbox.api.OutboxEventSelectApi;
import whitekim.practice.outbox.dto.response.ResOutboxEventInfo;
import whitekim.practice.payment.exception.InvalidPaymentException;
import whitekim.practice.payment.dto.request.ChargePaymentInfo;
import whitekim.practice.common.event.OrderRequestPaymentEvent;
import whitekim.practice.payment.service.PaymentService;

import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

@Component
@RequiredArgsConstructor
@Slf4j
public class PaymentEventListener {
    private final PaymentService paymentService;
    private final OrderService orderService;

    private final OutboxEventSelectApi outboxEventSelectApi;
    private final ObjectMapper om;

    // 결제처리 진행
    @KafkaListener(topics = "order-request-payment-event")
    public void handleProcessPayment(
            @Payload OrderRequestPaymentEvent requestEvent,
            @Header(KafkaHeaders.RECEIVED_KEY) String paymentKey
    ) {
        log.info("[Payment] 결제 처리 진행 | 주문ID : {}, 청구금액 : {}", requestEvent.orderId(), requestEvent.chargeAmount());
        log.info("[Payment] 결제 처리 진행 | 카프카키 : {}", paymentKey);

        if(!isExistEvent("order-request-payment-event", requestEvent)) {
            // 이미 처리된 진행
            log.info("[Payment] 저장된 주문 이벤트가 존재하지 않습니다. | 주문ID : {}, 청구금액 : {}", requestEvent.orderId(), requestEvent.chargeAmount());
            return;
        }

        RespOrderInfo orderInfo = orderService.getOrderInfo(requestEvent.orderId());

        if(orderInfo.orderStatus() != OrderStatus.WAITING) {
            // 이미 처리된 진행
            log.info("[Payment] 이미 결제가 완료된 주문정보입니다. | 주문ID : {}, 청구금액 : {}", requestEvent.orderId(), requestEvent.chargeAmount());
            return;
        }

        try {
            paymentService.chargePayment(new ChargePaymentInfo(requestEvent.chargeAmount(), requestEvent.memberId(), requestEvent.orderId()));
        } catch (InvalidPaymentException e) {
            log.info("[Payment] 결제 처리 진행 중 오류 발생");
        }
    }

    /**
     * 이벤트 저장여부 조회
     * @param eventName - 이벤트명
     * @param event     - 비교 이벤트
     * @return
     */
    private boolean isExistEvent(String eventName, OrderRequestPaymentEvent event) {
        List<ResOutboxEventInfo> eventList = outboxEventSelectApi.getEventListbyName(eventName);

        return eventList.stream()
                .map(e -> om.readValue(e.eventContent(), OrderRequestPaymentEvent.class))
                .anyMatch(e -> Objects.equals(e, event));
    }
}
