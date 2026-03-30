import http from 'k6/http';
import { check } from 'k6';
import { Rate, Counter } from 'k6/metrics';

const errorRate = new Rate('errors');
const timeouts = new Counter('timeouts');

export const options = {
    vus: 10,
    duration: '15s',
};

const BASE_URL = 'http://localhost:8080';

export default function () {
    const res = http.post(`${BASE_URL}/api/orders/with-notification`, JSON.stringify({
        userId: Math.floor(Math.random() * 1000) + 1,
        totalAmount: Math.floor(Math.random() * 100000) + 1000,
    }), {
        headers: { 'Content-Type': 'application/json' },
        timeout: '10s',
    });

    const success = res.status === 201;
    check(res, { 'status 201': () => success });
    errorRate.add(!success);
    if (!success) timeouts.add(1);
}
