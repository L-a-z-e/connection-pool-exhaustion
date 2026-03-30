import http from 'k6/http';
import { check, sleep } from 'k6';
import { Rate, Trend } from 'k6/metrics';

const errorRate = new Rate('errors');
const queryDuration = new Trend('order_query_duration');

export const options = {
    stages: [
        { duration: '5s', target: 30 },
        { duration: '15s', target: 30 },
        { duration: '5s', target: 0 },
    ],
    thresholds: {
        http_req_failed: ['rate<0.5'],
    },
};

const BASE_URL = 'http://localhost:8080';

export default function () {
    const userId = Math.floor(Math.random() * 10000) + 1;

    const res = http.get(`${BASE_URL}/api/orders?userId=${userId}&status=PAID`);

    check(res, {
        'status 200': (r) => r.status === 200,
    });
    errorRate.add(res.status !== 200);
    queryDuration.add(res.timings.duration);

    sleep(0.05);
}
