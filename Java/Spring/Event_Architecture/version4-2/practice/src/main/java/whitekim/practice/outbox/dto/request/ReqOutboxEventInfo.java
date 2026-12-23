package whitekim.practice.outbox.dto.request;

import whitekim.practice.outbox.entity.OutboxEvent;

public record ReqOutboxEventInfo(
        String idempotentKey,
        String eventName,
        String eventContent
) {
    public OutboxEvent toEntity() {
        return new OutboxEvent(idempotentKey, eventName, eventContent);
    }
}
