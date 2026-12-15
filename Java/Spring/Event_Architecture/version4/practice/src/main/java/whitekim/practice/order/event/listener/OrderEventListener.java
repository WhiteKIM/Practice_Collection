package whitekim.practice.order.event.listener;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.KafkaHeaders;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;
import whitekim.practice.order.dto.response.RespOrderInfo;
import whitekim.practice.order.service.OrderService;
import whitekim.practice.common.event.PaymentFailedEvent;
import whitekim.practice.common.event.PaymentSuccessEvent;
import whitekim.practice.order.type.OrderStatus;
import whitekim.practice.outbox.api.OutboxEventSelectApi;
import whitekim.practice.outbox.dto.response.ResOutboxEventInfo;

import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

@Component
@RequiredArgsConstructor
@Slf4j
public class OrderEventListener {
    private final OrderService orderService;
//    private final Set<String> keySet = ConcurrentHashMap.newKeySet();

    private final OutboxEventSelectApi outboxEventSelectApi;
    private final ObjectMapper om;

    @KafkaListener(topics = "payment-success-event")
    public void successPaymentProcess(
            @Payload PaymentSuccessEvent successEvent,
            @Header(KafkaHeaders.RECEIVED_KEY) String successOrderKey
    ) {
        boolean isCompleteOrderPayment = orderService.getOrderStatus(successEvent.orderId());

        // 성공 -> 성공
        // 성공 -> 실패
        // 실패 -> 실패
        // 실패 -> 성공
        //     └ 성공(재고확보 성공) -> PENDING_RESOLUTION
        //     └ 성공(재고확보 실패) -> STOCK_RESERVATION_FAILED

        if(!isExistEvent("payment-success-event", successOrderKey)) {
            // 이벤트 발행 성공 | 트랜잭션 실패
            log.info("[Payment] 확인되지 않은 결제정보입니다. | 주문 ID : {}, 결제 ID : {}, 결제 금액 : {}",
                    successEvent.orderId(),
                    successEvent.paymentId(),
                    successEvent.chargeAmount()
            );
            return;
        }

        // 키가 이미 등록되어 있고, 주문 상태가 이미 완료된 경우
        if(isExistEvent("payment-success-event", successOrderKey) && isCompleteOrderPayment) {
            log.info("[Payment] 이미 처리 완료된 주문입니다. | 주문 ID : {}, 결제 ID : {}, 결제 금액 : {}",
                    successEvent.orderId(),
                    successEvent.paymentId(),
                    successEvent.chargeAmount()
            );
            return;
        }

        // 실패 -> 결제 성공 고려

        log.info("[Payment] 결제 성공 | 주문 ID : {}, 결제 ID : {}, 결제 금액 : {}",
                successEvent.orderId(),
                successEvent.paymentId(),
                successEvent.chargeAmount()
        );
        log.info("[Payment] 결제 성공 | 카프카키 : {}", successOrderKey);

        // 주문상태 : 성공 | 결제ID : 입력
        orderService.processSuccessPayment(successEvent.orderId(), successEvent.paymentId(), successEvent.chargeAmount());
    }

    @KafkaListener(topics = "payment-failed-event")
    public void failedPaymentProcess(
            @Payload PaymentFailedEvent failedEvent,
            @Header(KafkaHeaders.RECEIVED_KEY) String failedOrderKey
    ) {
        if(!isExistEvent("payment-failed-event", failedOrderKey)) {
            log.info("[Payment] 확인할 수 없는 실패정보입니다. | 주문 ID : {}", failedEvent.orderId());
            return;
        }

        log.info("[Payment] 결제 실패 | 주문 ID : {}", failedEvent.orderId());
        log.info("[Payment] 결제 실패 | 카프카키 : {}", failedOrderKey);

        orderService.processFailedPayment(failedEvent.orderId());
    }

    /**
     * 이벤트 저장여부 조회
     * @param eventName - 이벤트명
     * @param key       - 비교할 멱등키
     * @return
     */
    private boolean isExistEvent(String eventName, String key) {
        List<ResOutboxEventInfo> eventList = outboxEventSelectApi.getEventListbyName(eventName);

        return eventList.stream().map(e -> e.idempotentKey())
                .anyMatch(k -> k.equals(key));
    }
}
