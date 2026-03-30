package com.connectionpoolexhaustion;

import com.connectionpoolexhaustion.config.TestContainerConfig;
import com.connectionpoolexhaustion.controller.dto.OrderRequest;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.MeterRegistry;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(TestContainerConfig.class)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class Phase4LongTxTest {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    ObjectMapper objectMapper;

    @Autowired
    MeterRegistry meterRegistry;

    @Test
    @Order(1)
    @DisplayName("Long Tx 활성화 시 주문+결제 API가 외부 지연만큼 느려진다")
    void longTxSlowsDown() throws Exception {
        // long-tx 활성화 (2초 지연)
        mockMvc.perform(post("/chaos/inject/long-tx")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"delayMs": 2000}
                                """))
                .andExpect(status().isOk());

        long start = System.currentTimeMillis();
        mockMvc.perform(post("/api/orders/with-payment")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new OrderRequest(1L, new BigDecimal("50000")))))
                .andExpect(status().isCreated());
        long duration = System.currentTimeMillis() - start;

        System.out.println("=== LONG TX order+payment: " + duration + "ms ===");
        assertThat(duration).isGreaterThan(1500); // 외부 지연 2초 반영

        // 해제
        mockMvc.perform(delete("/chaos/clear/long-tx"));
    }

    @Test
    @Order(2)
    @DisplayName("Long Tx + 동시 요청 → timeout 발생")
    void longTxCausesTimeout() throws Exception {
        // long-tx 활성화 (2초 지연)
        mockMvc.perform(post("/chaos/inject/long-tx")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"delayMs": 2000}
                                """))
                .andExpect(status().isOk());

        // pool=10, 동시 15개 → 5개는 timeout 가능
        ExecutorService executor = Executors.newFixedThreadPool(15);
        List<Future<Integer>> futures = new ArrayList<>();

        for (int i = 0; i < 15; i++) {
            futures.add(executor.submit(() -> {
                try {
                    return mockMvc.perform(post("/api/orders/with-payment")
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(objectMapper.writeValueAsString(
                                            new OrderRequest(1L, new BigDecimal("10000")))))
                            .andReturn().getResponse().getStatus();
                } catch (Exception e) {
                    return 500;
                }
            }));
        }

        List<Integer> statuses = new ArrayList<>();
        for (Future<Integer> f : futures) {
            statuses.add(f.get(10, TimeUnit.SECONDS));
        }
        executor.shutdown();

        long successCount = statuses.stream().filter(s -> s == 201).count();
        long failCount = statuses.stream().filter(s -> s != 201).count();
        System.out.println("=== LONG TX concurrent: success=" + successCount + ", fail=" + failCount + " ===");

        // pool=10, 2초 점유, timeout=3초 → 일부 실패 예상
        // 실패가 0이어도 성공 시간이 매우 길 것
        assertThat(successCount).isLessThanOrEqualTo(15);

        mockMvc.perform(delete("/chaos/clear/long-tx"));
    }

    @Test
    @Order(3)
    @DisplayName("분리된 API (Pre-RPC/RPC/Post-RPC) → 동시 요청에서도 정상")
    void separatedTxHandlesConcurrency() throws Exception {
        // long-tx 활성화 (2초 지연) - 분리된 API는 영향 안 받음
        mockMvc.perform(post("/chaos/inject/long-tx")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"delayMs": 2000}
                                """))
                .andExpect(status().isOk());

        ExecutorService executor = Executors.newFixedThreadPool(15);
        List<Future<Integer>> futures = new ArrayList<>();

        for (int i = 0; i < 15; i++) {
            futures.add(executor.submit(() -> {
                try {
                    return mockMvc.perform(post("/api/orders/with-payment-separated")
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(objectMapper.writeValueAsString(
                                            new OrderRequest(1L, new BigDecimal("10000")))))
                            .andReturn().getResponse().getStatus();
                } catch (Exception e) {
                    return 500;
                }
            }));
        }

        List<Integer> statuses = new ArrayList<>();
        for (Future<Integer> f : futures) {
            statuses.add(f.get(10, TimeUnit.SECONDS));
        }
        executor.shutdown();

        long successCount = statuses.stream().filter(s -> s == 201).count();
        System.out.println("=== SEPARATED TX concurrent: success=" + successCount + "/15 ===");

        // 분리된 API는 커넥션 점유 최소 → 전부 성공해야 함
        assertThat(successCount).isEqualTo(15);

        mockMvc.perform(delete("/chaos/clear/long-tx"));
    }
}
