package com.connectionpoolexhaustion.controller;

import com.zaxxer.hikari.HikariDataSource;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import javax.sql.DataSource;
import java.util.Map;

@RestController
@RequestMapping("/admin")
@RequiredArgsConstructor
public class AdminController {

    private final DataSource dataSource;

    @PostMapping("/pool-size/{size}")
    public ResponseEntity<Map<String, Object>> setPoolSize(@PathVariable int size) {
        HikariDataSource hikari = (HikariDataSource) dataSource;
        int oldSize = hikari.getMaximumPoolSize();
        hikari.setMaximumPoolSize(size);
        hikari.setMinimumIdle(size);
        return ResponseEntity.ok(Map.of(
                "oldSize", oldSize,
                "newSize", size,
                "currentActive", hikari.getHikariPoolMXBean().getActiveConnections(),
                "currentIdle", hikari.getHikariPoolMXBean().getIdleConnections()
        ));
    }

    @GetMapping("/pool-stats")
    public ResponseEntity<Map<String, Object>> getPoolStats() {
        HikariDataSource hikari = (HikariDataSource) dataSource;
        return ResponseEntity.ok(Map.of(
                "maximumPoolSize", hikari.getMaximumPoolSize(),
                "minimumIdle", hikari.getMinimumIdle(),
                "active", hikari.getHikariPoolMXBean().getActiveConnections(),
                "idle", hikari.getHikariPoolMXBean().getIdleConnections(),
                "total", hikari.getHikariPoolMXBean().getTotalConnections(),
                "pending", hikari.getHikariPoolMXBean().getThreadsAwaitingConnection()
        ));
    }
}
