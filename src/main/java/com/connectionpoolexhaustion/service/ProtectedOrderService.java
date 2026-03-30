package com.connectionpoolexhaustion.service;

import com.connectionpoolexhaustion.controller.dto.OrderRequest;
import com.connectionpoolexhaustion.controller.dto.OrderResponse;
import com.connectionpoolexhaustion.domain.Order;
import com.connectionpoolexhaustion.repository.OrderRepository;
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Service
@RequiredArgsConstructor
public class ProtectedOrderService {

    private final OrderRepository orderRepository;

    @CircuitBreaker(name = "orderService", fallbackMethod = "createOrderFallback")
    @Transactional
    public OrderResponse createOrder(OrderRequest request) {
        Order order = new Order(request.userId(), request.totalAmount());
        Order saved = orderRepository.save(order);
        return OrderResponse.from(saved);
    }

    private OrderResponse createOrderFallback(OrderRequest request, Throwable t) {
        log.warn("Circuit breaker fallback triggered: {}", t.getMessage());
        return null; // Controller에서 null 체크하여 503 응답
    }
}
