package whitekim.practice.payment.service;

import lombok.RequiredArgsConstructor;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;
import whitekim.practice.common.config.AppConfig;
import whitekim.practice.common.utils.IdempotencyKeyUtils;
import whitekim.practice.outbox.api.OutboxEventSaveApi;
import whitekim.practice.outbox.api.OutboxEventSelectApi;
import whitekim.practice.outbox.dto.request.ReqOutboxEventInfo;
import whitekim.practice.payment.exception.InvalidPaymentException;
import whitekim.practice.payment.dto.request.ChargePaymentInfo;
import whitekim.practice.payment.dto.response.RespPaymentInfo;
import whitekim.practice.payment.entity.Payment;
import whitekim.practice.common.event.PaymentFailedEvent;
import whitekim.practice.common.event.PaymentSuccessEvent;
import whitekim.practice.payment.repository.PaymentRepository;
import whitekim.practice.payment.type.PaymentStatus;

import java.util.List;

@Service
@Transactional
@RequiredArgsConstructor
public class PaymentService {
    private final PaymentRepository paymentRepository;
    private final AppConfig config;

    // OUTBOX
    private final OutboxEventSaveApi outboxEventSaveApi;
    private final ObjectMapper om;

    // phase 3
    private final KafkaTemplate<String, Object> kafkaTemplate;

    public RespPaymentInfo getPaymentInfo(Long paymentId) {
        Payment payment = paymentRepository
                .findById(paymentId)
                .orElseThrow(InvalidPaymentException::new);

        return RespPaymentInfo.toDto(payment);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void chargePayment(ChargePaymentInfo chargeInfo) {
        if(!config.isAvailableProcessPayment()) {
            // 이벤트 저장 및 발행
            String key = IdempotencyKeyUtils.generateKey(chargeInfo.orderId());
            PaymentFailedEvent paymentFailedEvent = new PaymentFailedEvent(chargeInfo.orderId());

            outboxEventSaveApi.saveEvent(new ReqOutboxEventInfo("payment-failed-event", om.writeValueAsString(paymentFailedEvent)));

            kafkaTemplate.send("payment-failed-event", key, paymentFailedEvent);

            throw new InvalidPaymentException("현재 결제를 처리할 수 없습니다.");
        }

        Payment payment = chargeInfo.toEntity();
        payment.changePaymentStatus(PaymentStatus.CONFIRM);


        Payment paymentResult = paymentRepository.save(payment);

        // 이벤트 저장 및 발행
        String key = IdempotencyKeyUtils.generateKey(chargeInfo.orderId());
        PaymentSuccessEvent paymentSuccessEvent = new PaymentSuccessEvent(chargeInfo.orderId(), paymentResult.getId(), chargeInfo.chargePrice());

        outboxEventSaveApi.saveEvent(new ReqOutboxEventInfo("payment-success-event", om.writeValueAsString(paymentSuccessEvent)));

        kafkaTemplate.send("payment-success-event", key, paymentSuccessEvent);
    }

    public List<RespPaymentInfo> getAllPaymentInfo() {
        return paymentRepository.findAll()
                .stream()
                .map(RespPaymentInfo::toDto)
                .toList();
    }
}
