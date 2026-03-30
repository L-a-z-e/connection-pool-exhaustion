package com.connectionpoolexhaustion;

import com.connectionpoolexhaustion.config.TestContainerConfig;
import com.connectionpoolexhaustion.domain.Order;
import com.connectionpoolexhaustion.repository.OrderRepository;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(TestContainerConfig.class)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class Phase3SlowQueryTest {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    OrderRepository orderRepository;

    @Autowired
    DataSource dataSource;

    @Test
    @org.junit.jupiter.api.Order(1)
    @DisplayName("대량 데이터 투입 (10만 건) + 인덱스 없는 상태 확인")
    void insertBulkDataAndVerifyNoIndex() throws Exception {
        // 10만 건 배치 삽입 (테스트 환경이므로 100만 대신 10만)
        try (Connection conn = dataSource.getConnection();
             Statement stmt = conn.createStatement()) {

            stmt.execute("SET SESSION sql_log_bin=0");
            stmt.execute("SET SESSION unique_checks=0");

            Order.OrderStatus[] statuses = Order.OrderStatus.values();
            int batchSize = 1000;
            for (int batch = 0; batch < 100; batch++) {
                StringBuilder sb = new StringBuilder();
                sb.append("INSERT INTO orders (user_id, status, total_amount, created_at, updated_at) VALUES ");
                for (int j = 0; j < batchSize; j++) {
                    if (j > 0) sb.append(",");
                    long userId = ThreadLocalRandom.current().nextLong(1, 10001);
                    String status = statuses[ThreadLocalRandom.current().nextInt(statuses.length)].name();
                    int amount = ThreadLocalRandom.current().nextInt(1000, 100001);
                    sb.append(String.format("(%d,'%s',%d,NOW(),NOW())", userId, status, amount));
                }
                stmt.execute(sb.toString());
            }
        }

        long count = orderRepository.count();
        assertThat(count).isGreaterThanOrEqualTo(100_000);

        // 인덱스 없음 확인: EXPLAIN으로 type=ALL (풀스캔)
        try (Connection conn = dataSource.getConnection();
             Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery(
                     "EXPLAIN SELECT * FROM orders WHERE user_id = 1 AND status = 'PAID'")) {
            rs.next();
            String type = rs.getString("type");
            assertThat(type).isEqualTo("ALL"); // 풀스캔
        }
    }

    @Test
    @org.junit.jupiter.api.Order(2)
    @DisplayName("인덱스 없이 조회 → 느린 응답 확인")
    void slowQueryWithoutIndex() throws Exception {
        long start = System.currentTimeMillis();

        mockMvc.perform(get("/api/orders")
                        .param("userId", "1")
                        .param("status", "PAID"))
                .andExpect(status().isOk());

        long duration = System.currentTimeMillis() - start;
        System.out.println("=== WITHOUT INDEX: " + duration + "ms ===");
        // 10만 건 풀스캔이므로 수백 ms 이상 예상
        assertThat(duration).isGreaterThan(50);
    }

    @Test
    @org.junit.jupiter.api.Order(3)
    @DisplayName("복합 인덱스 추가 후 → 빠른 응답 확인")
    void fastQueryWithIndex() throws Exception {
        // 인덱스 추가
        try (Connection conn = dataSource.getConnection();
             Statement stmt = conn.createStatement()) {
            stmt.execute("CREATE INDEX idx_orders_user_status ON orders (user_id, status)");
        }

        // EXPLAIN 확인: ref 또는 range
        try (Connection conn = dataSource.getConnection();
             Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery(
                     "EXPLAIN SELECT * FROM orders WHERE user_id = 1 AND status = 'PAID'")) {
            rs.next();
            String type = rs.getString("type");
            System.out.println("=== EXPLAIN type after index: " + type + " ===");
            assertThat(type).isIn("ref", "range", "const");
        }

        // 조회 속도 확인
        long start = System.currentTimeMillis();

        mockMvc.perform(get("/api/orders")
                        .param("userId", "1")
                        .param("status", "PAID"))
                .andExpect(status().isOk());

        long duration = System.currentTimeMillis() - start;
        System.out.println("=== WITH INDEX: " + duration + "ms ===");
        // 인덱스 타면 수 ms
        assertThat(duration).isLessThan(500);
    }
}
