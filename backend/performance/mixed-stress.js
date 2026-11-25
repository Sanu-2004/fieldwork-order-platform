import http from 'k6/http';
import { check, fail, sleep } from 'k6';
import { Counter, Rate, Trend } from 'k6/metrics';
import exec from 'k6/execution';

const baseUrl = __ENV.PERF_BASE_URL || 'http://gateway-service:8080';
if (baseUrl !== 'http://gateway-service:8080' && !/^http:\/\/(localhost|127\.0\.0\.1):\d+$/.test(baseUrl)) {
  throw new Error('This test targets the local Compose stack.');
}

const checkoutFailed = new Rate('checkout_failed');
const workflowDuration = new Trend('checkout_workflow_ms', true);
const completed = new Counter('checkout_completed');

export const options = {
  summaryTrendStats: ['avg', 'med', 'p(95)', 'p(99)', 'max'],
  scenarios: {
    catalog: {
      executor: 'ramping-arrival-rate', exec: 'readCatalog', startRate: 10, timeUnit: '1s',
      preAllocatedVUs: 65, maxVUs: 160, gracefulStop: '10s',
      stages: [
        { duration: '10s', target: 40 }, { duration: '15s', target: 100 },
        { duration: '20s', target: 200 }, { duration: '20s', target: 300 },
        { duration: '10s', target: 0 },
      ],
    },
    checkout: {
      executor: 'ramping-arrival-rate', exec: 'checkout', startRate: 1, timeUnit: '1s',
      preAllocatedVUs: 24, maxVUs: 90, gracefulStop: '20s',
      stages: [
        { duration: '10s', target: 2 }, { duration: '15s', target: 4 },
        { duration: '20s', target: 7 }, { duration: '20s', target: 10 },
        { duration: '10s', target: 0 },
      ],
    },
  },
  thresholds: {
    checks: ['rate>0.99'],
    http_req_failed: ['rate<0.01'],
    'http_req_duration{workload:catalog}': ['p(95)<350'],
    'http_req_duration{workload:checkout}': ['p(95)<1200'],
    checkout_failed: ['rate<0.01'],
    checkout_workflow_ms: ['p(95)<6000'],
    checkout_completed: ['count>=100'],
    dropped_iterations: ['count==0'],
  },
};

function request(method, path, { token, body, key, workload = 'fixture', endpoint, expectedStatus } = {}) {
  const headers = { Accept: 'application/json' };
  if (token) headers.Authorization = 'Bearer ' + token;
  if (body) headers['Content-Type'] = 'application/json';
  if (key) headers['Idempotency-Key'] = key;
  return http.request(method, baseUrl + path, body ? JSON.stringify(body) : null, {
    headers, tags: { name: endpoint ?? path, workload }, timeout: '10s',
    responseCallback: expectedStatus ? http.expectedStatuses(expectedStatus) : undefined,
  });
}

function requireStatus(response, status, action) {
  if (response.status !== status) fail(action + ' returned HTTP ' + response.status);
  return response.json();
}

export function setup() {
  if (!__ENV.ADMIN_PASSWORD) fail('Run the project setup script before starting the stress test.');
  const unique = Date.now().toString(36);
  const email = 'perf-' + unique + '@example.test';
  const password = 'perf-' + unique + '-' + Math.random().toString(36).slice(2);
  requireStatus(request('POST', '/api/auth/register', { body: { email, password, name: 'Load Test Customer' } }), 201, 'Register');
  const user = requireStatus(request('POST', '/api/auth/login', { body: { email, password } }), 200, 'Customer sign-in');
  const admin = requireStatus(request('POST', '/api/auth/login', {
    body: { email: __ENV.ADMIN_EMAIL || 'admin@example.test', password: __ENV.ADMIN_PASSWORD },
  }), 200, 'Admin sign-in');
  const fixture = requireStatus(request('POST', '/api/products', {
    token: admin.accessToken,
    body: { sku: 'LOAD-' + unique.toUpperCase(), name: 'Load Test Product', description: 'Temporary stress fixture',
      category: 'OTHER', unitPriceCents: 4500, initialStock: 5000 },
  }), 201, 'Create fixture');
  const products = requireStatus(request('GET', '/api/products?size=30'), 200, 'List catalog').content;
  const catalogIds = products.filter(item => item.sku.startsWith('FW-')).map(item => item.id);
  return { user: user.accessToken, admin: admin.accessToken, fixture, catalogIds: catalogIds.length ? catalogIds : [fixture.id] };
}

export function readCatalog(data) {
  const iteration = exec.scenario.iterationInTest;
  const response = iteration % 6 === 0
    ? request('GET', '/api/products?size=12&sort=PRICE_LOW', { workload: 'catalog', endpoint: 'Catalog list' })
    : request('GET', '/api/products/' + data.catalogIds[iteration % data.catalogIds.length],
      { workload: 'catalog', endpoint: 'Catalog product' });
  check(response, { 'catalog returned 200': result => result.status === 200 });
}

function uuidForIteration() {
  return 'c0ffee00-0000-4000-8000-' + exec.scenario.iterationInTest.toString(16).padStart(12, '0');
}

function awaitStatus(data, id, status) {
  const deadline = Date.now() + 13000;
  do {
    const response = request('GET', '/api/orders/' + id, {
      token: data.user, workload: 'checkout', endpoint: 'Read order',
    });
    if (response.status !== 200) return false;
    const order = response.json();
    if (order.status === status) return true;
    if (order.status === 'CANCELLED') return false;
    sleep(0.3);
  } while (Date.now() < deadline);
  return false;
}

export function checkout(data) {
  const started = Date.now();
  const success = completeCheckout(data, uuidForIteration());
  checkoutFailed.add(!success);
  check(success, { 'checkout reached confirmation': result => result === true });
  if (success) {
    completed.add(1);
    workflowDuration.add(Date.now() - started);
  }
}

function completeCheckout(data, key) {
  const lookup = request('GET', '/api/orders/by-key/' + key, {
    token: data.user, workload: 'checkout', endpoint: 'Find existing order', expectedStatus: 404,
  });
  if (lookup.status !== 404) return false;
  const quote = request('POST', '/api/orders/quote', {
    token: data.user, workload: 'checkout', endpoint: 'Quote checkout',
    body: { items: [{ productId: data.fixture.id, quantity: 1 }] },
  });
  if (quote.status !== 200 || !quote.json('canCheckout')) return false;
  const attempt = request('POST', '/api/orders', {
    token: data.user, key, workload: 'checkout', endpoint: 'Place order',
    body: { items: [{ productId: data.fixture.id, quantity: 1,
      expectedUnitPriceCents: quote.json('items.0.unitPriceCents') }] },
  });
  if (attempt.status !== 202) return false;
  const id = attempt.json('id');
  if (!awaitStatus(data, id, 'AWAITING_PAYMENT')) return false;
  const payment = request('POST', '/api/payments', {
    token: data.user, workload: 'checkout', endpoint: 'Submit payment',
    body: { orderId: id, simulation: 'APPROVE' },
  });
  return payment.status === 202 && awaitStatus(data, id, 'CONFIRMED');
}

export function teardown(data) {
  requireStatus(request('PUT', '/api/products/' + data.fixture.id, {
    token: data.admin, body: { name: data.fixture.name, description: data.fixture.description,
      unitPriceCents: data.fixture.unitPriceCents, active: false },
  }), 200, 'Archive stress fixture');
}

export function handleSummary(data) {
  const metrics = data.metrics;
  const report = {
    requests: metrics.http_reqs?.values.count,
    requestsPerSecond: metrics.http_reqs?.values.rate,
    requestFailureRate: metrics.http_req_failed?.values.rate,
    catalogP95Ms: metrics['http_req_duration{workload:catalog}']?.values['p(95)'],
    checkoutHttpP95Ms: metrics['http_req_duration{workload:checkout}']?.values['p(95)'],
    checkoutWorkflowP95Ms: metrics.checkout_workflow_ms?.values['p(95)'],
    completedCheckouts: metrics.checkout_completed?.values.count,
    checkoutFailureRate: metrics.checkout_failed?.values.rate,
    droppedIterations: metrics.dropped_iterations?.values.count ?? 0,
    thresholds: Object.fromEntries(Object.entries(metrics).filter(([, metric]) => metric.thresholds)
      .map(([name, metric]) => [name, metric.thresholds])),
  };
  return {
    stdout: '\n' + JSON.stringify(report, null, 2) + '\n',
    '/results/mixed-stress.json': JSON.stringify({ report, metrics }, null, 2),
  };
}
