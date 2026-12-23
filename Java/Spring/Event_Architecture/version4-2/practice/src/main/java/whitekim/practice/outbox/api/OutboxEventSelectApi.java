package whitekim.practice.outbox.api;

import whitekim.practice.outbox.dto.response.ResOutboxEventInfo;

import java.util.List;

public interface OutboxEventSelectApi {
    ResOutboxEventInfo getEventInfo(Long id);
    List<ResOutboxEventInfo> getEventListbyName(String eventName);
}
