package whitekim.practice.payment.service;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;
import whitekim.practice.common.config.AppConfig;
import whitekim.practice.common.utils.IdempotencyKeyUtils;
import whitekim.practice.outbox.api.OutboxEventSaveApi;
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
//    private final KafkaTemplate<String, Object> kafkaTemplate;

    public RespPaymentInfo getPaymentInfo(Long paymentId) {
        Payment payment = paymentRepository
                .findById(paymentId)
                .orElseThrow(InvalidPaymentException::new);

        return RespPaymentInfo.toDto(payment);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void chargePayment(ChargePaymentInfo chargeInfo) {
        // 멱등키 생성
        String key = IdempotencyKeyUtils.generateKey(chargeInfo.orderId());

        // 이미 존재하는 결제정보 확인
        if(paymentRepository.findByIdempotentKey(key).isPresent()) {
            return;
        }

        // 결제정보 생성
        Payment payment = chargeInfo.toEntity();
        payment.setIdempotentKey(key);

        Payment paymentResult = paymentRepository.saveAndFlush(payment);

        if(!config.isAvailableProcessPayment()) {
            PaymentFailedEvent paymentFailedEvent = new PaymentFailedEvent(chargeInfo.orderId());

            // 실패 이벤트 저장 및 결제정보 수정
            outboxEventSaveApi.saveEvent(new ReqOutboxEventInfo(key, "payment-failed-event", om.writeValueAsString(paymentFailedEvent)));
            payment.changePaymentStatus(PaymentStatus.FAILED);

            return;
        }

        payment.changePaymentStatus(PaymentStatus.CONFIRM);
        PaymentSuccessEvent paymentSuccessEvent = new PaymentSuccessEvent(chargeInfo.orderId(), paymentResult.getId(), chargeInfo.chargePrice());
        outboxEventSaveApi.saveEvent(new ReqOutboxEventInfo(key, "payment-success-event", om.writeValueAsString(paymentSuccessEvent)));
    }

    public List<RespPaymentInfo> getAllPaymentInfo() {
        return paymentRepository.findAll()
                .stream()
                .map(RespPaymentInfo::toDto)
                .toList();
    }
}
