package whitekim.practice.outbox.entity;

import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Table(name = "tb_event")
public class OutboxEvent {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String idempotentKey;   // 이벤트 멱등키
    private String eventName;       // 이벤트명
    private String eventContent;    // JSON 문자열

    public OutboxEvent(String idempotentKey,String eventName, String eventContent) {
        this.idempotentKey = idempotentKey;
        this.eventName = eventName;
        this.eventContent = eventContent;
    }
}
