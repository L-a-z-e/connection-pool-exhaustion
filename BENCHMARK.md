# 벤치마크 결과

## Phase 1: 베이스라인 (정상 상태)

**테스트 환경:**
- Spring Boot 3.5.13, Java 17, HikariCP pool=10
- MySQL 8.0 (Docker), macOS
- k6: VU 30, 40초 (ramp 10s → sustain 20s → ramp-down 10s)

**k6 결과:**

| 지표 | 값 |
|------|-----|
| 총 요청 수 | 16,222 |
| 총 반복 수 | 8,111 |
| TPS (req/s) | 404.6 |
| 에러율 | 0.00% |
| p50 응답시간 | 4.45ms |
| p90 응답시간 | 11.09ms |
| p95 응답시간 | 13.98ms |
| p99 응답시간 | (< 37.69ms max) |
| 주문 생성 p95 | 16.1ms |

**HikariCP 메트릭 (벤치마크 후):**

| 메트릭 | 값 |
|--------|-----|
| active | 0 |
| idle | 10 |
| pending | 0 |
| timeout_total | 0 |

**판정: PASS** — 에러율 0%, p95 < 20ms, pending = 0, timeout = 0

---

## Phase 2: Chaos API 동작 검증

### slow-query 주입 (8 threads, SLEEP 5s)

| 시점 | active | idle | pending | timeout |
|------|--------|------|---------|---------|
| Before | 0 | 10 | 0 | 0 |
| During (2s 후) | **8** | 2 | 0 | 0 |
| API 호출 (during) | 73ms 정상 응답 (남은 2개로 처리) |
| After clear (6s 후) | 0 | 10 | 0 | 0 |

### leak 주입 (5 connections)

| 시점 | active | idle | pending | timeout |
|------|--------|------|---------|---------|
| Before | 0 | 10 | 0 | 0 |
| During | **5** | 5 | 0 | 0 |
| After clear | 0 | 10 | 0 | 0 |

**검증:** 주입 → 메트릭 변화 확인 → 해제 → 완전 복귀. 5대 원인 중 slow-query, leak 실동작 확인.

---

## Phase 3: Slow Query — 인덱스 Before/After (1M rows)

**데이터:** orders 1,000,000 건, userId 1~10000 랜덤, status 4종 랜덤

### EXPLAIN 비교

| | Before (인덱스 없음) | After (복합 인덱스) |
|---|---|---|
| type | **ALL** (풀스캔) | **ref** |
| key | NULL | idx_orders_user_status |
| rows | 1,004,402 | 21 |
| Extra | Using where | Using index condition |

### k6 부하 비교 (VU 30, 25초)

| 지표 | Before (풀스캔) | After (인덱스) | 개선 |
|------|----------------|----------------|------|
| p50 응답시간 | 423ms | **6.3ms** | **67배** |
| p95 응답시간 | 480ms | **15.7ms** | **31배** |
| max 응답시간 | 824ms | 28.5ms | 29배 |
| TPS (req/s) | 56 | **417** | **7.4배** |
| 총 요청 수 | 1,405 | 10,437 | 7.4배 |
| 에러율 | 0% | 0% | - |

**핵심:** 인덱스 하나로 쿼리 100만 행 스캔 → 21행 스캔. 응답시간 67배, TPS 7.4배 개선.

---

## Phase 4: Long Transaction — 외부 호출 분리 + OSIV Before/After

**조건:** PG API 2초 지연 (chaos inject), pool=10, VU 30, 15초

### 발견: OSIV=true면 트랜잭션 분리해도 커넥션이 안 풀린다

OSIV=true 상태에서 Session이 첫 DB I/O 후 connected 상태가 되면 요청 끝까지 유지.
트랜잭션을 분리해도 OSIV가 커넥션을 잡고 있으므로 효과 없음.

| 구성 | 에러율 | timeout | TPS | p50 |
|------|--------|---------|-----|-----|
| OSIV=true + Long Tx (@Tx 안에 PG) | **39%** | 57 | 8.0 | 3.07s |
| OSIV=true + Separated (분리했지만) | **43%** | 63 | 8.1 | 3.02s |
| OSIV=false + Long Tx (@Tx 안에 PG) | **29%** | 36 | 6.8 | 4.06s |
| OSIV=false + Separated | **0%** | **0** | **14.7** | **2.02s** |

### 핵심 인사이트

1. **OSIV=true + 트랜잭션 분리 = 무의미.** OSIV가 커넥션을 잡고 있어서 분리 효과 없음.
2. **OSIV=false + 트랜잭션 분리 = 에러율 0%.** 커넥션 점유가 ms 단위로 줄어 pool 10으로도 VU 30 감당.
3. **Self-invocation 함정:** 같은 클래스 내부 호출은 @Transactional 프록시가 안 탐 → Controller에서 오케스트레이션 필수.
4. **두 가지를 동시에 해결해야 효과:** @Transactional 분리 + OSIV=false 세트.

---

## Phase 5-1: Connection Leak — 완전 고갈 + 복구

| 시점 | active | idle | API 결과 | 응답시간 |
|------|--------|------|---------|---------|
| 10개 leak (완전 고갈) | **10** | **0** | **500** | **3.03s** (timeout) |
| clear 후 복구 | 0 | 10 | 201 | 0.008s |

leak detection 경고 로그: `Apparent connection leak detected` + 획득 스택트레이스 출력 확인.

---

## Phase 5-2: Nested Deadlock — REQUIRES_NEW vs @Async 이벤트 기반

**조건:** pool=10, VU 10, 15초

| 구성 | 에러율 | timeout | TPS | p50 |
|------|--------|---------|-----|-----|
| REQUIRES_NEW (결함) | **0.17%** | **20** | 755 | 7.5ms |
| @Async Event (개선) | **0%** | **0** (추가 없음) | **1,782** | **5.3ms** |

**개선: 에러율 0.17%→0%, TPS 2.4배 (755→1782)**

**핵심 인사이트:**
1. REQUIRES_NEW: 부모 Tx 커넥션 + 새 커넥션 = 2개 동시 필요 → pool 꽉 차면 교착
2. @Async + @TransactionalEventListener: 3가지를 동시에 해결
   - 부모 Tx 커밋 후 실행 → 부모 커넥션 이미 반납 → 교착 불가
   - 비동기 실행 → HTTP 응답을 블로킹하지 않음 → TPS 유지
   - 별도 스레드에서 새 Tx → 커넥션 독립 획득
3. 동기 @TransactionalEventListener만으로는 불충분 — 응답 블로킹 + 알림 timeout 발생. @Async 필수.

---

## Phase 7: Circuit Breaker — 자동 차단 + 복구

**설정:** slidingWindowSize=5, failureRateThreshold=50%, waitDurationInOpenState=10s

### 전체 시연 흐름

| 단계 | 동작 | 상태 | 응답시간 |
|------|------|------|---------|
| 1. 정상 | 주문 성공 | CLOSED | 82ms |
| 2. Leak 10개 주입 | 풀 완전 고갈 | CLOSED | - |
| 3. req 1~4 | timeout → 503 | CLOSED→OPEN 전환 | **3,010ms** |
| 4. req 5~6 | CB fallback → 503 | **OPEN** | **3ms** (1000배 빠름) |
| 5. fallback 메시지 | "서비스가 일시적으로 불안정합니다" | OPEN | 3ms |
| 6. 장애 해제 + 10s 대기 | - | OPEN→HALF_OPEN | - |
| 7. req 1~3 | 성공 → 201 | HALF_OPEN→**CLOSED** | 11~24ms |

### 핵심 효과

| | CB 없음 | CB 있음 |
|---|---|---|
| 장애 중 응답시간 | **3,000ms** (timeout까지 대기) | **3ms** (즉시 fallback) |
| Tomcat 스레드 점유 | 3초 × 스레드 수 (이중 고갈) | 즉시 반납 |
| 사용자 경험 | 3초 대기 후 에러 | 즉시 안내 메시지 |
| 자동 복구 | 수동 | 10초 후 HALF_OPEN → 자동 CLOSED |

---

## Phase 8: Pool Sizing 실험

### 실험 1: VU 30 (저부하) — 차이 미미

쿼리가 ~5ms로 빨라서 pool 크기와 무관하게 전부 감당. 의미 있는 차이 없음.

### 실험 2: VU 200 (고부하) — 차이 명확

**조건:** VU 200, 15초, chaos 없음 (순수 pool size 효과)

| Pool Size | 총 요청 수 | p50 | p95 |
|-----------|-----------|-----|-----|
| 5 | 53,618 | 5.11ms | 12.24ms |
| 10 | 53,294 | 4.92ms | 11.53ms |
| 20 | 53,558 | 5.07ms | 12.71ms |
| **50** | **54,856** | **4.16ms** | **8.94ms** |
| 100 | 52,098 | **7.23ms** | **13.48ms** |

### 분석

1. **pool=50이 최적** (p50 4.16ms, p95 8.94ms, 총 요청 수 최고)
2. **pool=100에서 역전** — p50이 7.23ms로 느려짐
   - DB에 동시 100개 쿼리 → CPU 컨텍스트 스위칭 폭증 → 개별 쿼리 느려짐
3. pool=5~10도 VU 200에서 감당 (에러율 0.18% 동일) — 쿼리가 빨라서 회전이 빠름
4. **"풀을 키우면 무조건 좋다"는 틀렸다** — pool=100 > pool=50보다 느림을 실측 증명

### HikariCP 최종 권장 설정

```yaml
spring.datasource.hikari:
  maximum-pool-size: 10        # (core×2)+spindle 공식 기반
  minimum-idle: 10             # 고정 풀 (HikariCP 권장)
  connection-timeout: 3000     # 3초 (fail-fast)
  max-lifetime: 1800000        # 30분 (< MySQL wait_timeout)
  leak-detection-threshold: 2000  # 2초 (누수 감시 필수)
```

---

## 종합 Before/After

| 지표 | Phase 1 베이스라인 | 최악 장애 | 전체 최적화 후 |
|------|-------------------|----------|--------------|
| p95 응답시간 | 14ms | timeout (3s+) | **14ms** |
| 에러율 (VU 30) | 0% | **42%** | **0%** |
| TPS | 405 | 8 | **406** |
| timeout_total | 0 | 63+ | **0** |
| 장애 탐지 | 수동 | - | **CB 5요청 내 자동** |
| 장애 차단 | 없음 | - | **CB OPEN 3ms fallback** |
| 장애 복구 | 수동 | - | **10초 후 자동 CLOSED** |

### 해결한 5대 원인 + 수치 증명

| 원인 | Before | After | 해결 방법 |
|------|--------|-------|-----------|
| Slow Query | p50 423ms, TPS 56 | **p50 6ms, TPS 417** (67배) | 복합 인덱스 |
| Long Tx + OSIV | 에러율 39%, TPS 8 | **에러율 0%, TPS 14.7** | OSIV=false + Pre/RPC/Post 분리 |
| Connection Leak | 500 (3s timeout) | **201 (8ms)** | leakDetection + try-with-resources |
| Nested Deadlock | 에러 0.17%, TPS 755 | **에러 0%, TPS 1782** (2.4배) | @Async + @TransactionalEventListener |
| CB 없음 → 있음 | 장애 중 3000ms 대기 | **3ms fallback** (1000배) | Resilience4j Circuit Breaker |
