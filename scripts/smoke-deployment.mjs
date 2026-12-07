import { randomUUID } from 'node:crypto';
import { setTimeout as delay } from 'node:timers/promises';

const port = process.env.ORDERFLOW_DEPLOY_PORT ?? '8074';
const origin = `http://127.0.0.1:${port}`;
const fixture = randomUUID();
const email = process.env.ORDERFLOW_BOOTSTRAP_ADMIN_EMAIL;
const password = process.env.ORDERFLOW_BOOTSTRAP_ADMIN_PASSWORD;
const monitoringMode = process.env.ORDERFLOW_EXPECT_MONITORING ?? 'false';

if (process.env.ORDERFLOW_DEPLOY_SMOKE_FIXTURE !== '1' || !email || !password) {
  throw new Error('Use a disposable deployment with explicit ORDERFLOW_DEPLOY_SMOKE_FIXTURE=1 and bootstrap credentials.');
}

async function fetchRoute(path, init = {}) {
  return fetch(`${origin}${path}`, { signal: AbortSignal.timeout(32000), redirect: 'manual', ...init });
}

function check(condition, message) {
  if (!condition) throw new Error(message);
}

async function api(path, { body, token, statuses = [200] } = {}) {
  const headers = { 'X-Correlation-Id': fixture };
  if (token) headers.Authorization = `Bearer ${token}`;
  if (body !== undefined) headers['Content-Type'] = 'application/json';
  const response = await fetchRoute(path, {
    method: body === undefined ? 'GET' : 'POST', headers, body: JSON.stringify(body),
  });
  check(statuses.includes(response.status), `${path} returned HTTP ${response.status}`);
  return (await response.json()).data;
}

async function until(label, checkCondition) {
  const deadline = Date.now() + 90000;
  do {
    if (await checkCondition()) return;
    await delay(1500);
  } while (Date.now() < deadline);
  throw new Error(`Timed out waiting for ${label}`);
}

const spa = await fetchRoute('/orders');
check(spa.ok, 'The SPA fallback failed');
const jsAsset = (await spa.text()).match(/src="(\/assets\/[^"\s]+\.js)"/)?.[1];
check(jsAsset && (await fetchRoute(jsAsset)).ok, 'Vite entry asset was unavailable');
check((await fetchRoute('/healthz')).status === 204, 'Proxy health check failed');
console.log('PASS SPA navigation, static asset and reverse proxy health');

for (const route of ['/actuator/prometheus', '/services/orders/actuator/health', '/v3/api-docs', '/api/v1/auth/internal/service-token']) {
  check((await fetchRoute(route)).status === 404, `${route} was exposed at the reverse proxy`);
}
const anonymous = await fetchRoute('/api/v1/orders');
check(anonymous.status === 401, `Anonymous Order API read returned HTTP ${anonymous.status} instead of 401`);
const login = await api('/api/v1/auth/login', { body: { email, password } });
const token = login.accessToken;
check(token, 'Auth did not issue an access token');
const get = (path) => api(path, { token });
const create = (path, body) => api(path, { body, token, statuses: [200, 201, 202] });
check((await fetchRoute('/.well-known/jwks.json')).ok, 'JWKS was unavailable');
const capabilities = await get('/api/v1/payments/simulation-capabilities');
check(capabilities.controlsEnabled === false, 'Failure simulation controls were enabled');
console.log('PASS authentication, public JWKS and restricted management and service routes');

const category = await create('/api/v1/inventory/categories', { code: fixture, name: 'Deployment fixture category' });
const warehouse = await create('/api/v1/inventory/warehouses', {
  code: fixture, name: 'Deployment fixture warehouse', region: 'Test Region', city: 'Test City', country: 'US', capacityUnits: 100,
});
const products = [];
for (const line of [1, 2]) {
  const product = await create('/api/v1/inventory/products', {
    sku: `${fixture}-${line}`, name: `Deployment fixture product ${line}`, categoryId: category.id, unitPrice: 10, currency: 'USD',
  });
  await create('/api/v1/inventory/stock/receive', {
    productId: product.id, warehouseId: warehouse.id, quantity: 4, reason: 'Disposable deployment fixture stock', idempotencyKey: randomUUID(),
  });
  products.push(product);
}
const stock = await get(`/api/v1/inventory/stock?warehouseId=${warehouse.id}`);
check(stock.content.length === 2 && stock.content.every((row) => row.availableQuantity === 4), 'Stock receipts were not persisted');
console.log('PASS warehouse, two catalog items and committed inventory receipts');

const customer = await create('/api/v1/orders/customers', {
  customerCode: fixture, fullName: 'Deployment Fixture Customer', email: `${fixture}@fixture.example`,
});
const orderInput = {
  customerId: customer.id, warehouseId: warehouse.id, idempotencyKey: randomUUID(),
  items: products.map(({ id }) => ({ productId: id, warehouseId: warehouse.id, quantity: 1 })),
};
const order = await create('/api/v1/orders', orderInput);
const orderPath = `/api/v1/orders/${order.id}`;
check((await create('/api/v1/orders', orderInput)).id === order.id, 'Order replay created a second order');
await until('Saga stock reservations', async () => (await get(orderPath)).status === 'AWAITING_PAYMENT');
const payment = await create('/api/v1/payments', {
  orderId: order.id, idempotencyKey: randomUUID(), paymentMethod: 'SIMULATED_CARD',
  paymentTokenRef: 'tok_deployment_fixture', captureImmediately: true,
});
check(payment.id, 'Payment was not persisted');
await until('Saga payment confirmation', async () => (await get(orderPath)).status === 'CONFIRMED');
await until('fulfilment notification', async () =>
  (await get('/api/v1/notifications?size=30')).content.some(({ orderId }) => orderId === order.id));
console.log('PASS idempotent order, real broker Saga, simulated payment capture and persisted notification');

if (monitoringMode === 'true') {
  await until('Grafana availability', async () => {
    const state = await get('/api/v1/platform/monitoring');
    return state.status === 'AVAILABLE' && new URL(state.dashboardUrl).origin === process.env.ORDERFLOW_GRAFANA_PUBLIC_ORIGIN;
  });
  console.log('PASS authorized monitoring availability and public dashboard URL');
} else {
  const expected = monitoringMode === 'unreachable' ? 'UNREACHABLE' : 'DISABLED';
  const state = await get('/api/v1/platform/monitoring');
  check(state.status === expected, `Monitoring returned ${state.status} instead of ${expected}`);
  console.log(`PASS monitoring reports ${expected.toLowerCase()} before collection`);
}
