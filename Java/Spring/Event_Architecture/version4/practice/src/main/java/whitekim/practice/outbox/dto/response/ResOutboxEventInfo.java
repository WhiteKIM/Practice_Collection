package whitekim.practice.outbox.dto.response;

import whitekim.practice.outbox.entity.OutboxEvent;

public record ResOutboxEventInfo(
        String idempotentKey,
        String eventName,
        String eventContent
) {
    public static ResOutboxEventInfo toDto(OutboxEvent event) {
        return new ResOutboxEventInfo(event.getIdempotentKey(), event.getEventName(), event.getEventContent());
    }
}
