package whitekim.practice.order.api;

import whitekim.practice.order.dto.response.RespOrderInfo;

public interface OrderSelectApi {
    RespOrderInfo getOrderInfo(Long orderId);
}
