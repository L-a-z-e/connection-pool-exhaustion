import http from 'k6/http';
import { check, sleep } from 'k6';
import { Rate, Trend } from 'k6/metrics';

const errorRate = new Rate('errors');
const orderCreateDuration = new Trend('order_create_duration');

export const options = {
    stages: [
        { duration: '10s', target: 30 },
        { duration: '20s', target: 30 },
        { duration: '10s', target: 0 },
    ],
    thresholds: {
        http_req_failed: ['rate<0.01'],
        http_req_duration: ['p(99)<500'],
    },
};

const BASE_URL = 'http://localhost:8080';

export default function () {
    // 주문 생성
    const createRes = http.post(`${BASE_URL}/api/orders`, JSON.stringify({
        userId: Math.floor(Math.random() * 1000) + 1,
        totalAmount: Math.floor(Math.random() * 100000) + 1000,
    }), {
        headers: { 'Content-Type': 'application/json' },
    });

    check(createRes, {
        'create status 201': (r) => r.status === 201,
    });
    errorRate.add(createRes.status !== 201);
    orderCreateDuration.add(createRes.timings.duration);

    // 주문 조회
    if (createRes.status === 201) {
        const orderId = JSON.parse(createRes.body).id;
        const getRes = http.get(`${BASE_URL}/api/orders/${orderId}`);

        check(getRes, {
            'get status 200': (r) => r.status === 200,
        });
        errorRate.add(getRes.status !== 200);
    }

    sleep(0.1);
}
