package com.connectionpoolexhaustion.config;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.CommandLineRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.concurrent.ThreadLocalRandom;

@Slf4j
@Component
@Profile("!test")
@RequiredArgsConstructor
public class DataInitializer implements CommandLineRunner {

    private final DataSource dataSource;

    @Override
    public void run(String... args) throws Exception {
        try (Connection conn = dataSource.getConnection();
             Statement stmt = conn.createStatement()) {

            ResultSet rs = stmt.executeQuery("SELECT COUNT(*) FROM orders");
            rs.next();
            long count = rs.getLong(1);

            if (count >= 100_000) {
                log.info("Orders already has {} rows, skipping init", count);
                return;
            }

            log.info("Inserting 1,000,000 orders...");
            long start = System.currentTimeMillis();

            String[] statuses = {"PENDING", "PAID", "FAILED", "CANCELLED"};
            int batchSize = 1000;
            int totalBatches = 1000; // 1000 * 1000 = 1M

            for (int batch = 0; batch < totalBatches; batch++) {
                StringBuilder sb = new StringBuilder();
                sb.append("INSERT INTO orders (user_id, status, total_amount, created_at, updated_at) VALUES ");
                for (int j = 0; j < batchSize; j++) {
                    if (j > 0) sb.append(",");
                    long userId = ThreadLocalRandom.current().nextLong(1, 10001);
                    String status = statuses[ThreadLocalRandom.current().nextInt(statuses.length)];
                    int amount = ThreadLocalRandom.current().nextInt(1000, 100001);
                    sb.append(String.format("(%d,'%s',%d,NOW(),NOW())", userId, status, amount));
                }
                stmt.execute(sb.toString());

                if ((batch + 1) % 100 == 0) {
                    log.info("Inserted {} / {} batches ({} rows)",
                            batch + 1, totalBatches, (batch + 1) * batchSize);
                }
            }

            long elapsed = System.currentTimeMillis() - start;
            log.info("Inserted 1,000,000 orders in {}ms", elapsed);
        }
    }
}
