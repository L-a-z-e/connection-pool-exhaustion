package com.connectionpoolexhaustion.service;

import com.connectionpoolexhaustion.domain.Notification;
import com.connectionpoolexhaustion.repository.NotificationRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionalEventListener;

@Slf4j
@Service
@RequiredArgsConstructor
public class NotificationService {

    private final NotificationRepository notificationRepository;

    /**
     * 결함 버전: REQUIRES_NEW → 부모 트랜잭션의 커넥션 + 새 커넥션 = 2개 동시 필요.
     * pool이 꽉 차면 교착 상태 발생.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void sendNotificationRequiresNew(Long orderId) {
        Notification notification = new Notification(orderId, Notification.NotificationType.ORDER_CONFIRM);
        notification.sent();
        notificationRepository.save(notification);
        log.debug("Notification sent (REQUIRES_NEW) for order {}", orderId);
    }

    /**
     * 개선 버전: @Async + @TransactionalEventListener
     * 1. 부모 Tx 커밋 후 실행 → 부모 커넥션 이미 반납 → 교착 불가
     * 2. 비동기 실행 → HTTP 응답을 블로킹하지 않음 → TPS 유지
     * 3. 별도 스레드에서 새 Tx 시작 → 커넥션 독립 획득
     */
    @Async
    @TransactionalEventListener
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void handleOrderCreatedEvent(OrderCreatedEvent event) {
        Notification notification = new Notification(event.orderId(), Notification.NotificationType.ORDER_CONFIRM);
        notification.sent();
        notificationRepository.save(notification);
        log.debug("Notification sent (async event) for order {}", event.orderId());
    }

    public record OrderCreatedEvent(Long orderId) {}
}
