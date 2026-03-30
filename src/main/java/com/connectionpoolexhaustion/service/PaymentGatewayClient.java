package com.connectionpoolexhaustion.service;

import com.connectionpoolexhaustion.chaos.ChaosService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.UUID;

@Slf4j
@Component
@RequiredArgsConstructor
public class PaymentGatewayClient {

    private final ChaosService chaosService;

    /**
     * 외부 PG사 승인 API 호출 시뮬레이션.
     * long-tx chaos가 활성화되면 지연을 추가한다.
     */
    public String approve(Long orderId, java.math.BigDecimal amount) {
        int delayMs = chaosService.getLongTxDelayMs();
        if (delayMs > 0) {
            log.debug("PG approve: simulating {}ms delay for order {}", delayMs, orderId);
            try {
                Thread.sleep(delayMs);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        return "PG-" + UUID.randomUUID().toString().substring(0, 8);
    }
}
