package whitekim.practice.outbox.service;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import whitekim.practice.outbox.api.OutboxEventSaveApi;
import whitekim.practice.outbox.api.OutboxEventSelectApi;
import whitekim.practice.outbox.dto.request.ReqOutboxEventInfo;
import whitekim.practice.outbox.dto.response.ResOutboxEventInfo;
import whitekim.practice.outbox.entity.OutboxEvent;
import whitekim.practice.outbox.repository.OutboxRepository;

import java.util.List;
import java.util.NoSuchElementException;

@Service
@RequiredArgsConstructor
@Transactional
public class OutboxService implements OutboxEventSelectApi, OutboxEventSaveApi {
    private final OutboxRepository outboxRepository;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void saveEvent(ReqOutboxEventInfo outboxEventInfo) {
        outboxRepository.save(outboxEventInfo.toEntity());
    }

    @Override
    public ResOutboxEventInfo getEventInfo(Long id) {
        OutboxEvent outboxEvent = outboxRepository.findById(id).orElseThrow(NoSuchElementException::new);

        return ResOutboxEventInfo.toDto(outboxEvent);
    }

    @Override
    public List<ResOutboxEventInfo> getEventListbyName(String eventName) {
        List<OutboxEvent> eventList = outboxRepository.findAllByEventName(eventName);

        return eventList
                .stream().map(ResOutboxEventInfo::toDto)
                .toList();
    }
}
