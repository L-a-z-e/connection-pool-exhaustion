package com.connectionpoolexhaustion.service;

import com.connectionpoolexhaustion.chaos.ChaosService;
import com.connectionpoolexhaustion.controller.dto.OrderRequest;
import com.connectionpoolexhaustion.controller.dto.OrderResponse;
import com.connectionpoolexhaustion.domain.Order;
import com.connectionpoolexhaustion.repository.OrderRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
@RequiredArgsConstructor
public class OrderService {

    private final OrderRepository orderRepository;
    private final NotificationService notificationService;
    private final ChaosService chaosService;
    private final ApplicationEventPublisher eventPublisher;

    @Transactional
    public OrderResponse createOrder(OrderRequest request) {
        Order order = new Order(request.userId(), request.totalAmount());
        Order saved = orderRepository.save(order);
        return OrderResponse.from(saved);
    }

    /**
     * 주문 생성 + 알림.
     * nested-deadlock chaos 활성 시 → REQUIRES_NEW (결함)
     * 비활성 시 → 이벤트 기반 (개선)
     */
    @Transactional
    public OrderResponse createOrderWithNotification(OrderRequest request) {
        Order order = new Order(request.userId(), request.totalAmount());
        Order saved = orderRepository.save(order);

        if (chaosService.isNestedDeadlockActive()) {
            // 결함: REQUIRES_NEW → 같은 트랜잭션 안에서 새 커넥션 요청 → 교착 위험
            notificationService.sendNotificationRequiresNew(saved.getId());
        } else {
            // 개선: 이벤트 발행 → 트랜잭션 커밋 후 리스너가 처리
            eventPublisher.publishEvent(new NotificationService.OrderCreatedEvent(saved.getId()));
        }

        return OrderResponse.from(saved);
    }

    @Transactional(readOnly = true)
    public OrderResponse getOrder(Long id) {
        Order order = orderRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Order not found: " + id));
        return OrderResponse.from(order);
    }

    @Transactional(readOnly = true)
    public List<OrderResponse> getOrdersByUserAndStatus(Long userId, Order.OrderStatus status) {
        return orderRepository.findByUserIdAndStatus(userId, status)
                .stream()
                .map(OrderResponse::from)
                .toList();
    }
}
