package whitekim.practice.outbox.dto.request;

public class ReqOutboxEvent {
    private String eventName;
    private String eventContent;


    public ReqOutboxEvent(String eventName, String eventContent) {
        this.eventName = eventName;
        this.eventContent = eventContent;
    }
}
