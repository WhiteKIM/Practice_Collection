package whitekim.practice.payment.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import whitekim.practice.payment.entity.Payment;

import java.util.Optional;

public interface PaymentRepository extends JpaRepository<Payment, Long> {
    Optional<Payment> findByIdempotentKey(String idempotentKey);
}
