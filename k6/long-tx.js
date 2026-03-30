import http from 'k6/http';
import { check, sleep } from 'k6';
import { Rate, Trend } from 'k6/metrics';

const errorRate = new Rate('errors');
const paymentDuration = new Trend('payment_duration');

export const options = {
    stages: [
        { duration: '5s', target: 15 },
        { duration: '15s', target: 15 },
        { duration: '5s', target: 0 },
    ],
};

const BASE_URL = 'http://localhost:8080';

// ENV로 경로 선택: SEPARATED=1이면 분리 버전
const endpoint = __ENV.SEPARATED === '1'
    ? '/api/orders/with-payment-separated'
    : '/api/orders/with-payment';

export default function () {
    const res = http.post(`${BASE_URL}${endpoint}`, JSON.stringify({
        userId: Math.floor(Math.random() * 1000) + 1,
        totalAmount: Math.floor(Math.random() * 100000) + 1000,
    }), {
        headers: { 'Content-Type': 'application/json' },
        timeout: '10s',
    });

    check(res, {
        'status 201': (r) => r.status === 201,
    });
    errorRate.add(res.status !== 201);
    paymentDuration.add(res.timings.duration);

    sleep(0.05);
}
