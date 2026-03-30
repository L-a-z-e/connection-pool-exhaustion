package com.connectionpoolexhaustion.chaos;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.Statement;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

@Slf4j
@Service
@RequiredArgsConstructor
public class ChaosService {

    private final DataSource dataSource;

    private final Map<ChaosType, ChaosState> states = new ConcurrentHashMap<>();
    private final List<Future<?>> slowQueryFutures = Collections.synchronizedList(new ArrayList<>());
    private final List<Connection> leakedConnections = Collections.synchronizedList(new ArrayList<>());
    private ExecutorService slowQueryExecutor;

    // === Slow Query ===

    public ChaosState injectSlowQuery(int delaySeconds, int threadCount) {
        clearSlowQuery();
        slowQueryExecutor = Executors.newFixedThreadPool(threadCount);
        for (int i = 0; i < threadCount; i++) {
            Future<?> future = slowQueryExecutor.submit(() -> {
                while (!Thread.currentThread().isInterrupted()) {
                    try (Connection conn = dataSource.getConnection();
                         Statement stmt = conn.createStatement()) {
                        stmt.execute("SELECT SLEEP(" + delaySeconds + ")");
                    } catch (Exception e) {
                        if (Thread.currentThread().isInterrupted()) break;
                        log.debug("Slow query chaos thread interrupted: {}", e.getMessage());
                    }
                }
            });
            slowQueryFutures.add(future);
        }
        ChaosState state = ChaosState.active("slow-query",
                Map.of("delaySeconds", delaySeconds, "threadCount", threadCount));
        states.put(ChaosType.SLOW_QUERY, state);
        log.info("Chaos injected: slow-query (delay={}s, threads={})", delaySeconds, threadCount);
        return state;
    }

    public ChaosState clearSlowQuery() {
        slowQueryFutures.forEach(f -> f.cancel(true));
        slowQueryFutures.clear();
        if (slowQueryExecutor != null) {
            slowQueryExecutor.shutdownNow();
            slowQueryExecutor = null;
        }
        ChaosState state = ChaosState.inactive("slow-query");
        states.put(ChaosType.SLOW_QUERY, state);
        log.info("Chaos cleared: slow-query");
        return state;
    }

    // === Long Transaction ===

    public ChaosState injectLongTx(int delayMs) {
        ChaosState state = ChaosState.active("long-tx", Map.of("delayMs", delayMs));
        states.put(ChaosType.LONG_TX, state);
        log.info("Chaos injected: long-tx (delay={}ms)", delayMs);
        return state;
    }

    public ChaosState clearLongTx() {
        ChaosState state = ChaosState.inactive("long-tx");
        states.put(ChaosType.LONG_TX, state);
        log.info("Chaos cleared: long-tx");
        return state;
    }

    public boolean isLongTxActive() {
        ChaosState state = states.get(ChaosType.LONG_TX);
        return state != null && state.isActive();
    }

    public int getLongTxDelayMs() {
        ChaosState state = states.get(ChaosType.LONG_TX);
        if (state == null || !state.isActive()) return 0;
        return (int) state.getParams().getOrDefault("delayMs", 0);
    }

    // === Connection Leak ===

    public ChaosState injectLeak(int count) {
        clearLeak();
        for (int i = 0; i < count; i++) {
            try {
                Connection conn = dataSource.getConnection();
                leakedConnections.add(conn);
                log.info("Leaked connection #{}", i + 1);
            } catch (Exception e) {
                log.warn("Failed to leak connection: {}", e.getMessage());
            }
        }
        ChaosState state = ChaosState.active("leak",
                Map.of("count", leakedConnections.size()));
        states.put(ChaosType.LEAK, state);
        log.info("Chaos injected: leak (count={})", leakedConnections.size());
        return state;
    }

    public ChaosState clearLeak() {
        leakedConnections.forEach(conn -> {
            try {
                conn.close();
            } catch (Exception e) {
                log.debug("Error closing leaked connection: {}", e.getMessage());
            }
        });
        leakedConnections.clear();
        ChaosState state = ChaosState.inactive("leak");
        states.put(ChaosType.LEAK, state);
        log.info("Chaos cleared: leak");
        return state;
    }

    // === Nested Deadlock ===

    public ChaosState injectNestedDeadlock() {
        ChaosState state = ChaosState.active("nested-deadlock", Map.of());
        states.put(ChaosType.NESTED_DEADLOCK, state);
        log.info("Chaos injected: nested-deadlock (REQUIRES_NEW 경로 활성화)");
        return state;
    }

    public ChaosState clearNestedDeadlock() {
        ChaosState state = ChaosState.inactive("nested-deadlock");
        states.put(ChaosType.NESTED_DEADLOCK, state);
        log.info("Chaos cleared: nested-deadlock");
        return state;
    }

    public boolean isNestedDeadlockActive() {
        ChaosState state = states.get(ChaosType.NESTED_DEADLOCK);
        return state != null && state.isActive();
    }

    // === Status / Reset ===

    public Map<String, ChaosState> getStatus() {
        Map<String, ChaosState> result = new LinkedHashMap<>();
        for (ChaosType type : ChaosType.values()) {
            result.put(type.getKey(), states.getOrDefault(type, ChaosState.inactive(type.getKey())));
        }
        return result;
    }

    public void resetAll() {
        clearSlowQuery();
        clearLongTx();
        clearLeak();
        clearNestedDeadlock();
        log.info("Chaos reset: all cleared");
    }
}
