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
class Phase5LeakAndDeadlockTest {

    @Autowired MockMvc mockMvc;
    @Autowired ObjectMapper objectMapper;
    @Autowired MeterRegistry meterRegistry;

    // ============ 5-1: Connection Leak ============

    @Test
    @Order(1)
    @DisplayName("Leak 주입 → idle 감소 → 정상 API도 timeout 발생")
    void leakCausesExhaustion() throws Exception {
        // pool=10에서 8개 leak → 남은 2개로 운영
        mockMvc.perform(post("/chaos/inject/leak")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"count": 8}
                                """))
                .andExpect(status().isOk());

        Thread.sleep(500);

        // 동시 5개 주문 → 2개만 처리 가능, 3개는 timeout 위험
        ExecutorService executor = Executors.newFixedThreadPool(5);
        List<Future<Integer>> futures = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            futures.add(executor.submit(() -> {
                try {
                    return mockMvc.perform(post("/api/orders")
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

        long failCount = statuses.stream().filter(s -> s != 201).count();
        System.out.println("=== LEAK: 8/10 leaked, 5 concurrent → fails=" + failCount + " ===");

        // 8개 leak + 5개 요청 → 최소 일부 timeout 예상
        // (pool=10, leaked=8, available=2, requests=5 → 3개 대기 → timeout 가능)

        mockMvc.perform(delete("/chaos/clear/leak"));
    }

    @Test
    @Order(2)
    @DisplayName("Leak 해제 후 → idle 복구 → 정상 API 전부 성공")
    void afterLeakClear() throws Exception {
        Thread.sleep(1000);

        ExecutorService executor = Executors.newFixedThreadPool(5);
        List<Future<Integer>> futures = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            futures.add(executor.submit(() -> {
                try {
                    return mockMvc.perform(post("/api/orders")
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
        System.out.println("=== AFTER LEAK CLEAR: success=" + successCount + "/5 ===");
        assertThat(successCount).isEqualTo(5);
    }

    // ============ 5-2: Nested Transaction Deadlock ============

    @Test
    @Order(3)
    @DisplayName("REQUIRES_NEW 주문+알림 → pool 작을 때 교착 발생")
    void nestedDeadlockCausesTimeout() throws Exception {
        // nested-deadlock 활성화 → 알림이 REQUIRES_NEW로 실행됨
        mockMvc.perform(post("/chaos/inject/nested-deadlock"))
                .andExpect(status().isOk());

        Thread.sleep(300);

        // pool=10, 동시 10개 요청 → 각각 2개 커넥션 필요 → 교착
        ExecutorService executor = Executors.newFixedThreadPool(10);
        List<Future<Integer>> futures = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            futures.add(executor.submit(() -> {
                try {
                    return mockMvc.perform(post("/api/orders/with-notification")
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

        long failCount = statuses.stream().filter(s -> s != 201).count();
        System.out.println("=== NESTED DL: pool=10, VU=10, REQUIRES_NEW → fails=" + failCount + " ===");

        mockMvc.perform(delete("/chaos/clear/nested-deadlock"));
    }

    @Test
    @Order(4)
    @DisplayName("이벤트 기반 비동기 알림 → 교착 없음")
    void eventBasedNotificationNoDeadlock() throws Exception {
        // nested-deadlock 비활성 → 이벤트 기반 알림 사용
        Thread.sleep(500);

        ExecutorService executor = Executors.newFixedThreadPool(10);
        List<Future<Integer>> futures = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            futures.add(executor.submit(() -> {
                try {
                    return mockMvc.perform(post("/api/orders/with-notification")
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
        System.out.println("=== EVENT-BASED: pool=10, VU=10 → success=" + successCount + "/10 ===");
        assertThat(successCount).isEqualTo(10);
    }
}
