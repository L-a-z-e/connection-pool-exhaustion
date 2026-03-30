# DB Connection Pool Exhaustion Lab

HikariCP 커넥션 풀 고갈의 5대 원인을 재현하고, 각각에 대한 해결책을 벤치마크로 검증하는 프로젝트.

## Before / After

| 원인 | Before | After | 해결 방법 |
|------|--------|-------|-----------|
| **Slow Query** | p50 423ms, TPS 56 | p50 6ms, TPS 417 (**67배**) | 복합 인덱스 |
| **Long Tx + OSIV** | 에러율 39%, TPS 8 | 에러율 0%, TPS 14.7 | OSIV=false + Pre/RPC/Post 분리 |
| **Connection Leak** | 500 (3s timeout) | 201 (8ms) | leak-detection-threshold |
| **Nested Deadlock** | TPS 755, 에러 0.17% | TPS 1,782 (**2.4배**) | @Async + @TransactionalEventListener |
| **Cascading Failure** | 3,000ms 대기 | 3ms fallback (**1000배**) | Resilience4j Circuit Breaker |

## 기술 스택

- Java 17, Spring Boot 3.5.13, HikariCP
- JPA/Hibernate, MySQL 8.0
- Micrometer + Prometheus + Grafana
- Resilience4j Circuit Breaker
- k6 (부하 테스트), TestContainers (통합 테스트)
- Docker Compose, WireMock

## 프로젝트 구조

```
├── src/main/java/com/connectionpoolexhaustion/
│   ├── domain/          # Order, Payment, Notification 엔티티
│   ├── repository/      # JPA 리포지토리
│   ├── service/         # 비즈니스 로직 + 결함/개선 버전 공존
│   ├── controller/      # REST API + 오케스트레이션
│   ├── chaos/           # 장애 주입 프레임워크 (4가지 결함 시뮬레이션)
│   └── config/          # DataInitializer (100만 건 벌크 삽입)
│
├── src/test/java/       # Phase별 통합 테스트 (TestContainers)
├── k6/                  # 부하 테스트 스크립트
├── docker/              # Prometheus 알림 규칙, Grafana 대시보드
└── docker-compose.yml   # MySQL, Prometheus, Grafana, WireMock
```

## Phase별 학습 내용

### Phase 1 — Baseline & Monitoring

HikariCP 메트릭을 Prometheus로 수집하고 알림 규칙 설정.

- **3대 핵심 메트릭**: `active` → `pending` → `timeout` (active에서 잡으면 예방, timeout이면 이미 장애)
- 알림: 풀 포화(>80%), pending 발생, timeout 발생

### Phase 2 — Chaos Injection Framework

REST API로 4가지 결함을 실시간 주입/해제하는 프레임워크.

```
POST /chaos/inject/slow-query   {"delaySeconds": 5, "threadCount": 8}
POST /chaos/inject/leak         {"count": 10}
POST /chaos/inject/long-tx      {"delayMs": 2000}
POST /chaos/inject/nested-deadlock
DELETE /chaos/clear/{type}
```

### Phase 3 — Slow Query & Index Optimization

100만 건 테이블에서 풀스캔 → 복합 인덱스 적용.

```
-- Before: type=ALL, rows=1,004,402
-- After:  type=ref, rows=21
CREATE INDEX idx_orders_user_status ON orders (user_id, status);
```

| 지표 | Before | After |
|------|--------|-------|
| EXPLAIN rows | 1,004,402 | 21 |
| p50 | 423ms | **6.3ms** |
| TPS | 56 | **417** |

### Phase 4 — Long Transaction & OSIV

외부 PG 호출이 `@Transactional` 안에서 2초간 커넥션을 점유하는 문제.

**발견: OSIV=true면 트랜잭션을 분리해도 소용없다.**

```java
// 결함: 외부 호출이 @Transactional 안에 있음
@Transactional
public Payment processPaymentInTransaction(Long orderId) {
    Order order = orderRepository.findById(orderId).orElseThrow();
    String pgTxId = pgClient.approve(orderId, order.getTotalAmount()); // 2초 블로킹!
    // ...
}

// 개선: Controller가 오케스트레이션, 각 단계는 짧은 트랜잭션
// Pre-RPC → 주문 생성 (짧은 Tx)
// RPC     → PG 호출 (Tx 밖!)
// Post-RPC → 결제 완료 (짧은 Tx)
```

| 구성 | 에러율 | TPS |
|------|--------|-----|
| OSIV=true + Long Tx | 39% | 8.0 |
| OSIV=true + Separated | **43%** (여전히!) | 8.1 |
| OSIV=false + Separated | **0%** | **14.7** |

### Phase 5 — Connection Leak & Nested Deadlock

**Leak**: 커넥션 미반납 시 `leak-detection-threshold: 2000`으로 스택트레이스 출력하여 원인 코드 특정.

**Nested Deadlock**: `REQUIRES_NEW`가 부모 Tx 커넥션 + 새 커넥션 = 2개 동시 요구 → 풀 부족 시 교착.

```java
// 결함: REQUIRES_NEW → 부모 커넥션 + 새 커넥션 동시 필요
@Transactional(propagation = Propagation.REQUIRES_NEW)
public void sendNotificationRequiresNew(Long orderId) { ... }

// 개선: 부모 Tx 커밋 후 비동기 실행 → 커넥션 순차 사용
@Async
@TransactionalEventListener
@Transactional(propagation = Propagation.REQUIRES_NEW)
public void handleOrderCreatedEvent(OrderCreatedEvent event) { ... }
```

### Phase 7 — Circuit Breaker

풀 고갈 시 3초 타임아웃 대기 대신 즉시 fallback 응답.

```
정상 → [5건 중 50% 실패] → OPEN (3ms fallback)
→ [10초 대기] → HALF_OPEN (시험 요청)
→ [성공] → CLOSED (정상 복귀)
```

| | CB 없음 | CB 있음 |
|---|---------|---------|
| 장애 중 응답 | 3,000ms timeout | **3ms fallback** |
| Tomcat 스레드 | 3초간 점유 (이중 고갈) | 즉시 반납 |
| 복구 | 수동 | **10초 후 자동** |

### Phase 8 — Pool Sizing Experiment

**"풀을 키우면 좋다"는 틀렸다.**

| Pool Size | p50 | p95 | 비고 |
|-----------|-----|-----|------|
| 10 | 4.92ms | 11.53ms | 기본값 |
| **50** | **4.16ms** | **8.94ms** | **최적** |
| 100 | 7.23ms | 13.48ms | DB CPU 컨텍스트 스위칭 폭증 |

권장: `(CPU 코어 × 2) + spindle` 공식 기반, 고정 풀 사용.

## 실행 방법

### 인프라 실행

```bash
docker-compose up -d
```

- MySQL: `localhost:3307`
- Prometheus: `localhost:9090`
- Grafana: `localhost:3000` (admin/admin)
- WireMock: `localhost:8089`

### 애플리케이션 실행

```bash
./gradlew bootRun
```

시작 시 100만 건 주문 데이터 자동 삽입 (최초 1회).

### 테스트

```bash
# 전체 통합 테스트 (TestContainers → Docker 필요)
./gradlew test

# k6 부하 테스트
k6 run k6/baseline.js
k6 run k6/slow-query.js
k6 run k6/long-tx.js
k6 run k6/nested-deadlock.js
```

### Chaos API 사용 예시

```bash
# Slow Query 주입
curl -X POST localhost:8080/chaos/inject/slow-query \
  -H 'Content-Type: application/json' \
  -d '{"delaySeconds": 5, "threadCount": 8}'

# 상태 확인
curl localhost:8080/chaos/status

# 해제
curl -X DELETE localhost:8080/chaos/clear/slow-query

# 풀 통계 확인
curl localhost:8080/admin/pool-stats
```

## 벤치마크 상세

[BENCHMARK.md](BENCHMARK.md)에서 Phase별 k6 결과, EXPLAIN 비교, 메트릭 변화를 확인할 수 있습니다.
