package com.connectionpoolexhaustion.service;

import com.connectionpoolexhaustion.domain.Order;
import com.connectionpoolexhaustion.domain.Payment;
import com.connectionpoolexhaustion.repository.OrderRepository;
import com.connectionpoolexhaustion.repository.PaymentRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Service
@RequiredArgsConstructor
public class PaymentService {

    private final OrderRepository orderRepository;
    private final PaymentRepository paymentRepository;
    private final PaymentGatewayClient pgClient;

    /**
     * 결함 버전: 외부 PG 호출이 @Transactional 안에 있음.
     * PG 응답 대기 동안 커넥션을 점유한다.
     */
    @Transactional
    public Payment processPaymentInTransaction(Long orderId) {
        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> new IllegalArgumentException("Order not found: " + orderId));

        // 외부 PG 호출 — 트랜잭션 안! (커넥션 점유 중)
        String pgTxId = pgClient.approve(orderId, order.getTotalAmount());

        Payment payment = new Payment(orderId, order.getTotalAmount());
        payment.approve(pgTxId);
        paymentRepository.save(payment);

        order.pay();
        orderRepository.save(order);

        return payment;
    }

    /**
     * Post-RPC: 결제 저장 + 주문 상태 변경 (짧은 트랜잭션).
     * Controller에서 PG 호출 후 호출한다.
     */
    @Transactional
    public Payment completePayment(Long orderId, String pgTxId) {
        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> new IllegalArgumentException("Order not found: " + orderId));

        Payment payment = new Payment(orderId, order.getTotalAmount());
        payment.approve(pgTxId);
        paymentRepository.save(payment);

        order.pay();
        orderRepository.save(order);

        return payment;
    }
}
