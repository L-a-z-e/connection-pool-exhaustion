package com.connectionpoolexhaustion.controller;

import com.connectionpoolexhaustion.controller.dto.OrderRequest;
import com.connectionpoolexhaustion.controller.dto.OrderResponse;
import com.connectionpoolexhaustion.domain.Order;
import com.connectionpoolexhaustion.domain.Payment;
import com.connectionpoolexhaustion.service.OrderService;
import com.connectionpoolexhaustion.service.PaymentGatewayClient;
import com.connectionpoolexhaustion.service.PaymentService;
import com.connectionpoolexhaustion.service.ProtectedOrderService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/orders")
@RequiredArgsConstructor
public class OrderController {

    private final OrderService orderService;
    private final PaymentService paymentService;
    private final PaymentGatewayClient pgClient;
    private final ProtectedOrderService protectedOrderService;

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public OrderResponse createOrder(@RequestBody OrderRequest request) {
        return orderService.createOrder(request);
    }

    @GetMapping("/{id}")
    public OrderResponse getOrder(@PathVariable Long id) {
        return orderService.getOrder(id);
    }

    @GetMapping
    public List<OrderResponse> getOrders(
            @RequestParam Long userId,
            @RequestParam String status) {
        return orderService.getOrdersByUserAndStatus(userId, Order.OrderStatus.valueOf(status));
    }

    /**
     * 결함 버전: 외부 PG 호출이 @Transactional 안에 있어 커넥션 장기 점유.
     */
    @PostMapping("/with-payment")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> createOrderWithPayment(@RequestBody OrderRequest request) {
        OrderResponse order = orderService.createOrder(request);
        Payment payment = paymentService.processPaymentInTransaction(order.id());
        return Map.of("orderId", order.id(), "paymentId", payment.getId(),
                "pgTransactionId", payment.getPgTransactionId());
    }

    /**
     * 개선 버전: Pre-RPC/RPC/Post-RPC 분리.
     * Controller가 오케스트레이션 → 각 서비스 호출은 프록시를 통해 @Transactional 동작.
     */
    @PostMapping("/with-payment-separated")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> createOrderWithPaymentSeparated(@RequestBody OrderRequest request) {
        // Pre-RPC: 주문 생성 (짧은 Tx → 커넥션 즉시 반납)
        OrderResponse order = orderService.createOrder(request);

        // RPC: 외부 PG 호출 (트랜잭션 밖! 커넥션 없음!)
        String pgTxId = pgClient.approve(order.id(), request.totalAmount());

        // Post-RPC: 결제 완료 (짧은 Tx → 커넥션 즉시 반납)
        Payment payment = paymentService.completePayment(order.id(), pgTxId);

        return Map.of("orderId", order.id(), "paymentId", payment.getId(),
                "pgTransactionId", payment.getPgTransactionId());
    }

    /**
     * 주문 + 알림 (Nested Deadlock 재현/해결 대상).
     * chaos nested-deadlock 활성 시 → REQUIRES_NEW (결함)
     * 비활성 시 → 이벤트 기반 (개선)
     */
    @PostMapping("/with-notification")
    @ResponseStatus(HttpStatus.CREATED)
    public OrderResponse createOrderWithNotification(@RequestBody OrderRequest request) {
        return orderService.createOrderWithNotification(request);
    }

    /**
     * Circuit Breaker 보호 주문 API.
     * 장애 시 CB OPEN → fallback 즉시 응답 (커넥션 소모 0).
     */
    @PostMapping("/protected")
    public ResponseEntity<?> createProtectedOrder(@RequestBody OrderRequest request) {
        OrderResponse response = protectedOrderService.createOrder(request);
        if (response == null) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .body(Map.of("fallback", true, "message", "서비스가 일시적으로 불안정합니다. 잠시 후 재시도해주세요."));
        }
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }
}
