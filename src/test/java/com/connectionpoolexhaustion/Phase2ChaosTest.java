package com.connectionpoolexhaustion;

import com.connectionpoolexhaustion.config.TestContainerConfig;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(TestContainerConfig.class)
class Phase2ChaosTest {

    @Autowired
    MockMvc mockMvc;

    @Test
    @DisplayName("slow-query 주입 → 상태 확인 → 해제")
    void slowQueryInjectAndClear() throws Exception {
        // inject
        mockMvc.perform(post("/chaos/inject/slow-query")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"delaySeconds": 5, "threadCount": 2}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.type").value("slow-query"))
                .andExpect(jsonPath("$.active").value(true));

        // status
        mockMvc.perform(get("/chaos/status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.['slow-query'].active").value(true));

        // clear
        mockMvc.perform(delete("/chaos/clear/slow-query"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.type").value("slow-query"))
                .andExpect(jsonPath("$.active").value(false));

        // status after clear
        mockMvc.perform(get("/chaos/status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.['slow-query'].active").value(false));
    }

    @Test
    @DisplayName("long-tx 주입 → 상태 확인 → 해제")
    void longTxInjectAndClear() throws Exception {
        mockMvc.perform(post("/chaos/inject/long-tx")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"delayMs": 3000}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.type").value("long-tx"))
                .andExpect(jsonPath("$.active").value(true));

        mockMvc.perform(delete("/chaos/clear/long-tx"))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("leak 주입 → 상태 확인 → 해제")
    void leakInjectAndClear() throws Exception {
        mockMvc.perform(post("/chaos/inject/leak")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"count": 2}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.type").value("leak"))
                .andExpect(jsonPath("$.active").value(true));

        mockMvc.perform(delete("/chaos/clear/leak"))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("nested-deadlock 주입 → 상태 확인 → 해제")
    void nestedDeadlockInjectAndClear() throws Exception {
        mockMvc.perform(post("/chaos/inject/nested-deadlock"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.type").value("nested-deadlock"))
                .andExpect(jsonPath("$.active").value(true));

        mockMvc.perform(delete("/chaos/clear/nested-deadlock"))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("전체 리셋")
    void resetAll() throws Exception {
        // 여러 개 주입
        mockMvc.perform(post("/chaos/inject/slow-query")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"delaySeconds": 5, "threadCount": 1}
                        """));
        mockMvc.perform(post("/chaos/inject/leak")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"count": 1}
                        """));

        // 전체 리셋
        mockMvc.perform(post("/chaos/reset"))
                .andExpect(status().isOk());

        // 전부 비활성 확인
        mockMvc.perform(get("/chaos/status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.['slow-query'].active").value(false))
                .andExpect(jsonPath("$.['leak'].active").value(false));
    }

    @Test
    @DisplayName("존재하지 않는 타입 → 400")
    void unknownType() throws Exception {
        mockMvc.perform(post("/chaos/inject/unknown"))
                .andExpect(status().isBadRequest());
    }
}
