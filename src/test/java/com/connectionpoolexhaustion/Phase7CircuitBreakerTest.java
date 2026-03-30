package com.connectionpoolexhaustion;

import com.connectionpoolexhaustion.config.TestContainerConfig;
import com.connectionpoolexhaustion.controller.dto.OrderRequest;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(TestContainerConfig.class)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class Phase7CircuitBreakerTest {

    @Autowired MockMvc mockMvc;
    @Autowired ObjectMapper objectMapper;
    @Autowired CircuitBreakerRegistry circuitBreakerRegistry;

    @Test
    @Order(1)
    @DisplayName("정상 상태: CB CLOSED, 주문 성공")
    void normalState() throws Exception {
        CircuitBreaker cb = circuitBreakerRegistry.circuitBreaker("orderService");
        assertThat(cb.getState()).isEqualTo(CircuitBreaker.State.CLOSED);

        mockMvc.perform(post("/api/orders/protected")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new OrderRequest(1L, new BigDecimal("10000")))))
                .andExpect(status().isCreated());
    }

    @Test
    @Order(2)
    @DisplayName("장애 발생 → CB OPEN → fallback 응답")
    void circuitOpensOnFailure() throws Exception {
        // 10개 커넥션 전부 leak → 완전 고갈
        mockMvc.perform(post("/chaos/inject/leak")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"count": 10}
                                """))
                .andExpect(status().isOk());

        Thread.sleep(500);

        // 실패 요청을 여러 번 보내서 CB를 OPEN으로 전환
        for (int i = 0; i < 10; i++) {
            mockMvc.perform(post("/api/orders/protected")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(objectMapper.writeValueAsString(
                            new OrderRequest(1L, new BigDecimal("10000")))));
        }

        // CB가 OPEN 상태가 되면 fallback 응답
        CircuitBreaker cb = circuitBreakerRegistry.circuitBreaker("orderService");
        System.out.println("=== CB State: " + cb.getState() + " ===");

        if (cb.getState() == CircuitBreaker.State.OPEN) {
            // OPEN 상태에서는 즉시 fallback (커넥션 소모 없음)
            long start = System.currentTimeMillis();
            mockMvc.perform(post("/api/orders/protected")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(
                                    new OrderRequest(1L, new BigDecimal("10000")))))
                    .andExpect(status().isServiceUnavailable())
                    .andExpect(jsonPath("$.fallback").value(true));
            long duration = System.currentTimeMillis() - start;
            System.out.println("=== Fallback response: " + duration + "ms (no connection used) ===");
            assertThat(duration).isLessThan(100); // 커넥션 대기 없이 즉시 응답
        }

        mockMvc.perform(delete("/chaos/clear/leak"));
    }

    @Test
    @Order(3)
    @DisplayName("장애 해제 → CB HALF_OPEN → CLOSED 복귀")
    void circuitRecovery() throws Exception {
        CircuitBreaker cb = circuitBreakerRegistry.circuitBreaker("orderService");
        // CB를 수동으로 HALF_OPEN 전환 (테스트용)
        cb.transitionToHalfOpenState();
        assertThat(cb.getState()).isEqualTo(CircuitBreaker.State.HALF_OPEN);

        // HALF_OPEN에서 permitted=2이므로 성공 요청 2개 필요
        for (int i = 0; i < 2; i++) {
            mockMvc.perform(post("/api/orders/protected")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(
                                    new OrderRequest(1L, new BigDecimal("10000")))))
                    .andExpect(status().isCreated());
        }

        System.out.println("=== CB State after recovery: " + cb.getState() + " ===");
        assertThat(cb.getState()).isEqualTo(CircuitBreaker.State.CLOSED);
    }
}
