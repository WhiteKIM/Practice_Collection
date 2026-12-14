package whitekim.practice.outbox.api;

import whitekim.practice.outbox.dto.request.ReqOutboxEventInfo;

public interface OutboxEventSaveApi {
    void saveEvent(ReqOutboxEventInfo outboxEventInfo);
}
