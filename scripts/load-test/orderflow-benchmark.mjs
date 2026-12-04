#!/usr/bin/env node
import fs from 'node:fs';
import path from 'node:path';
import { performance } from 'node:perf_hooks';
import { randomUUID } from 'node:crypto';

function loadEnvFallback() {
  const candidates = [
    path.resolve(process.cwd(), '.env'),
    path.resolve(process.cwd(), '../../.env'),
  ];
  for (const candidate of candidates) {
    if (!fs.existsSync(candidate)) continue;
    const raw = fs.readFileSync(candidate, 'utf8');
    for (const line of raw.split(/\r?\n/)) {
      const trimmed = line.trim();
      if (!trimmed || trimmed.startsWith('#') || !trimmed.includes('=')) continue;
      const idx = trimmed.indexOf('=');
      const key = trimmed.slice(0, idx).trim();
      const val = trimmed.slice(idx + 1).trim();
      if (!process.env[key]) {
        process.env[key] = val;
      }
    }
    break;
  }
}

loadEnvFallback();

const GATEWAY = (process.env.ORDERFLOW_BENCHMARK_GATEWAY || 'http://localhost:8080').replace(/\/+$/, '');
const gatewayUrl = new URL(GATEWAY);
const isLoopback = ['localhost', '127.0.0.1', '[::1]'].includes(gatewayUrl.hostname);
const ADMIN_EMAIL = process.env.ORDERFLOW_BENCHMARK_EMAIL
  || (isLoopback ? process.env.ORDERFLOW_BOOTSTRAP_ADMIN_EMAIL || 'admin@orderflow.local' : '');
const ADMIN_PASSWORD = process.env.ORDERFLOW_BENCHMARK_PASSWORD
  || (isLoopback ? process.env.ORDERFLOW_BOOTSTRAP_ADMIN_PASSWORD : '');

if (!ADMIN_EMAIL || !ADMIN_PASSWORD || (!isLoopback && gatewayUrl.protocol !== 'https:') || gatewayUrl.username || gatewayUrl.password) {
  console.error('Use a loopback Gateway with local credentials, or provide explicit benchmark credentials and an HTTPS Gateway URL.');
  process.exit(1);
}

function percentile(sorted, p) {
  if (sorted.length === 0) return null;
  const idx = Math.min(sorted.length - 1, Math.max(0, Math.ceil((p / 100) * sorted.length) - 1));
  return Number(sorted[idx].toFixed(2));
}

function summarizeLatencies(name, concurrency, total, okCount, errCount, latenciesMs, elapsedMs, statusCounts) {
  const sorted = [...latenciesMs].sort((a, b) => a - b);
  const throughputRps = elapsedMs > 0 ? Number(((total / elapsedMs) * 1000).toFixed(2)) : 0;
  const errorRatePct = total > 0 ? Number(((errCount / total) * 100).toFixed(2)) : 0;
  return {
    stage: name,
    concurrency,
    requests: total,
    succeeded: okCount,
    failed: errCount,
    errorRatePct,
    durationMs: Number(elapsedMs.toFixed(1)),
    throughputRps,
    p50Ms: percentile(sorted, 50),
    p95Ms: percentile(sorted, 95),
    p99Ms: percentile(sorted, 99),
    minMs: sorted.length ? Number(sorted[0].toFixed(2)) : null,
    maxMs: sorted.length ? Number(sorted[sorted.length - 1].toFixed(2)) : null,
    statusCounts,
  };
}

async function apiJson(urlPath, { method = 'GET', token = null, body = null } = {}) {
  const t0 = performance.now();
  const headers = { Accept: 'application/json', 'X-Correlation-Id': `bench-${randomUUID().slice(0, 8)}` };
  if (token) headers.Authorization = `Bearer ${token}`;
  if (body !== null) headers['Content-Type'] = 'application/json';
  try {
    const res = await fetch(`${GATEWAY}${urlPath}`, {
      method,
      headers,
      body: body !== null ? JSON.stringify(body) : undefined,
      redirect: 'error',
      signal: AbortSignal.timeout(12000),
    });
    const json = await res.json().catch(() => null);
    return { status: res.status, ok: res.ok && json?.success === true, json, latencyMs: performance.now() - t0 };
  } catch (error) {
    return { status: error.name === 'TimeoutError' ? 'TIMEOUT' : 'TRANSPORT_ERROR', ok: false, json: null, latencyMs: performance.now() - t0 };
  }
}

async function runPool(items, concurrency, workerFn) {
  let cursor = 0;
  const results = new Array(items.length);
  const runners = Array.from({ length: Math.min(concurrency, items.length) }, async () => {
    while (true) {
      const idx = cursor++;
      if (idx >= items.length) break;
      results[idx] = await workerFn(items[idx], idx);
    }
  });
  await Promise.all(runners);
  return results;
}

async function runReadStage(stageName, urlPath, concurrency, totalRequests, token) {
  const items = Array.from({ length: totalRequests }, (_, i) => i);
  const t0 = performance.now();
  const results = await runPool(items, concurrency, () => apiJson(urlPath, { token }));
  const elapsedMs = performance.now() - t0;
  const latencies = results.map((r) => r.latencyMs);
  const statusCounts = {};
  let ok = 0;
  let err = 0;
  for (const r of results) {
    statusCounts[r.status] = (statusCounts[r.status] || 0) + 1;
    if (r.ok) ok++; else err++;
  }
  return summarizeLatencies(stageName, concurrency, totalRequests, ok, err, latencies, elapsedMs, statusCounts);
}

async function pollUntil(fn, timeoutMs = 15000, intervalMs = 150) {
  const deadline = performance.now() + timeoutMs;
  while (performance.now() < deadline) {
    const out = await fn();
    if (out) return out;
    await new Promise((r) => setTimeout(r, intervalMs));
  }
  return null;
}

async function main() {
  const loginRes = await apiJson('/api/v1/auth/login', {
    method: 'POST',
    body: { email: ADMIN_EMAIL, password: ADMIN_PASSWORD },
  });
  if (!loginRes.ok || !loginRes.json?.data?.accessToken) {
    throw new Error(`Admin login failed (${loginRes.status})`);
  }
  const token = loginRes.json.data.accessToken;
  const runTag = randomUUID().slice(0, 8).toUpperCase();

  // Setup clean isolated fixture entities via API Gateway
  const catRes = await apiJson('/api/v1/inventory/categories', {
    method: 'POST',
    token,
    body: { code: `BM-CAT-${runTag}`, name: `Benchmark Category ${runTag}`, description: 'Load test transient category' },
  });
  if (!catRes.ok) throw new Error(`Create category failed: ${catRes.status}`);
  const categoryId = catRes.json.data.id;

  const prodRes = await apiJson('/api/v1/inventory/products', {
    method: 'POST',
    token,
    body: {
      sku: `BM-SKU-${runTag}`,
      name: `Benchmark Switch ${runTag}`,
      categoryId,
      unitPrice: 25.00,
      currency: 'USD',
      reorderThreshold: 5,
      active: true,
    },
  });
  if (!prodRes.ok) throw new Error(`Create product failed: ${prodRes.status}`);
  const productId = prodRes.json.data.id;

  const whRes = await apiJson('/api/v1/inventory/warehouses', {
    method: 'POST',
    token,
    body: {
      code: `BM-WH-${runTag}`,
      name: `Benchmark Hub ${runTag}`,
      region: 'US-CENTRAL',
      city: 'Austin',
      country: 'USA',
      status: 'ACTIVE',
      capacityUnits: 100000,
    },
  });
  if (!whRes.ok) throw new Error(`Create warehouse failed: ${whRes.status}`);
  const warehouseId = whRes.json.data.id;

  const INITIAL_STOCK = 120;
  const stockRes = await apiJson('/api/v1/inventory/stock/receive', {
    method: 'POST',
    token,
    body: {
      productId,
      warehouseId,
      quantity: INITIAL_STOCK,
      reason: 'Benchmark initial seeding',
      referenceCode: `BM-RCV-${runTag}`,
      idempotencyKey: `BM-RCV-${runTag}`,
    },
  });
  if (!stockRes.ok) throw new Error(`Seed stock failed: ${stockRes.status}`);

  const custRes = await apiJson('/api/v1/orders/customers', {
    method: 'POST',
    token,
    body: {
      customerCode: `BM-CUST-${runTag}`,
      fullName: `Benchmark Buyer ${runTag}`,
      email: `bench.${runTag.toLowerCase()}@orderflow.local`,
      companyName: 'OrderFlow Benchmark',
      shippingAddress: '100 Telemetry Blvd',
      active: true,
    },
  });
  if (!custRes.ok) throw new Error(`Create customer failed: ${custRes.status}`);
  const customerId = custRes.json.data.id;

  const stages = [];
  // Warm up the routes before recording read performance.
  await runReadStage('Warm-up', '/api/v1/orders?page=0&size=20', 2, 10, token);
  stages.push(await runReadStage('Read Orders/Catalog (c=5)', '/api/v1/orders?page=0&size=20', 5, 40, token));
  stages.push(await runReadStage('Read Orders/Catalog (c=15)', '/api/v1/orders?page=0&size=20', 15, 75, token));
  stages.push(await runReadStage('Gateway Platform Health+Resilience (c=10)', '/api/v1/platform/resilience', 10, 30, token));
  stages.push(await runReadStage('High-Concurrency Read Burst (c=30)', '/api/v1/inventory/stock?page=0&size=20', 30, 120, token));

  // Progressive write + Async Saga completion latency stage: 20 concurrent orders (c=10)
  const writeItems = Array.from({ length: 20 }, (_, i) => ({
    key: `bench-ord-${runTag}-${i}`,
    qty: 1,
  }));
  const tOrdersStart = performance.now();
  const orderCreateResults = await runPool(writeItems, 10, async (item) => {
    const start = performance.now();
    const res = await apiJson('/api/v1/orders', {
      method: 'POST',
      token,
      body: {
        customerId,
        warehouseId,
        idempotencyKey: item.key,
        notes: 'Benchmark order',
        items: [{ productId, warehouseId, quantity: item.qty }],
      },
    });
    return { ...res, startedAt: start };
  });
  const ordersElapsedMs = performance.now() - tOrdersStart;
  const orderLatencies = orderCreateResults.map((r) => r.latencyMs);
  const orderStatusCounts = {};
  const createdOrders = [];
  for (const r of orderCreateResults) {
    orderStatusCounts[r.status] = (orderStatusCounts[r.status] || 0) + 1;
    if (r.ok && r.json?.data?.id) createdOrders.push({ id: r.json.data.id, startedAt: r.startedAt });
  }
  stages.push(summarizeLatencies(
    'Concurrent Order Creation (c=10)',
    10, writeItems.length, createdOrders.length, writeItems.length - createdOrders.length,
    orderLatencies, ordersElapsedMs, orderStatusCounts
  ));

  // Measure observed creation-to-AWAITING_PAYMENT convergence.
  const sagaReserveLatencies = [];
  const readyOrders = [];
  await runPool(createdOrders, 10, async (entry) => {
    const settled = await pollUntil(async () => {
      const r = await apiJson(`/api/v1/orders/${entry.id}`, { token });
      const st = r.json?.data?.status;
      if (st && st !== 'CREATED' && st !== 'INVENTORY_PENDING') return st;
      return null;
    }, 15000, 120);
    if (settled === 'AWAITING_PAYMENT') {
      sagaReserveLatencies.push(performance.now() - entry.startedAt);
      readyOrders.push(entry);
    }
  });

  // Run full E2E capture + Saga Confirmation latency across 10 of those orders (c=5)
  const confirmTargets = readyOrders.sort((a, b) => a.startedAt - b.startedAt).slice(0, 10);
  const fullConfirmLatencies = [];
  const tPayStart = performance.now();
  const payResults = await runPool(confirmTargets, 5, async (entry, idx) => {
    const payStarted = performance.now();
    const payRes = await apiJson('/api/v1/payments', {
      method: 'POST',
      token,
      body: {
        orderId: entry.id,
        idempotencyKey: `bench-pay-${runTag}-${idx}`,
        paymentMethod: 'SIMULATED_CARD',
        paymentTokenRef: `SIM-TOK-${runTag}-${idx}`,
        captureImmediately: true,
        simulationScenario: 'SUCCESS',
      },
    });
    return { ...payRes, payStarted, orderId: entry.id };
  });
  const payElapsedMs = performance.now() - tPayStart;
  await runPool(payResults.filter((result) => result.ok), 5, async (result) => {
    const confirmed = await pollUntil(async () => {
      const r = await apiJson(`/api/v1/orders/${result.orderId}`, { token });
      return r.json?.data?.status === 'CONFIRMED' ? true : null;
    }, 15000, 120);
    if (confirmed) fullConfirmLatencies.push(performance.now() - result.payStarted);
  });
  const payStatusCounts = {};
  for (const r of payResults) payStatusCounts[r.status] = (payStatusCounts[r.status] || 0) + 1;
  stages.push(summarizeLatencies(
    'Payment Capture Dispatch (c=5)',
    5, confirmTargets.length, payResults.filter((r) => r.ok).length, payResults.filter((r) => !r.ok).length,
    payResults.map((r) => r.latencyMs), payElapsedMs, payStatusCounts
  ));

  // Twenty 10-unit orders contend for the 100 units left after the first stage.
  const contendItems = Array.from({ length: 20 }, (_, i) => `bench-contend-${runTag}-${i}`);
  const tContendStart = performance.now();
  const contendResponses = await runPool(contendItems, 20, (key) => apiJson('/api/v1/orders', {
    method: 'POST',
    token,
    body: {
      customerId,
      warehouseId,
      idempotencyKey: key,
      notes: 'Stock contention oversell check',
      items: [{ productId, warehouseId, quantity: 10 }],
    },
  }));
  const contendElapsed = performance.now() - tContendStart;
  const contendCreated = contendResponses.filter((r) => r.ok && r.json?.data?.id).map((r) => r.json.data.id);

  let reservedOrConfirmedCount = 0;
  let rejectedCount = 0;
  let unresolvedCount = 0;
  await runPool(contendCreated, 10, async (orderId) => {
    const finalStatus = await pollUntil(async () => {
      const r = await apiJson(`/api/v1/orders/${orderId}`, { token });
      const st = r.json?.data?.status;
      if (st && st !== 'CREATED' && st !== 'INVENTORY_PENDING') return st;
      return null;
    }, 15000, 150);
    if (finalStatus === 'AWAITING_PAYMENT') reservedOrConfirmedCount++;
    else if (finalStatus === 'INVENTORY_FAILED') rejectedCount++;
    else unresolvedCount++;
  });

  // Check final stock balance via API (no negative or oversold stock!)
  const stockCheck = await apiJson(`/api/v1/inventory/stock?productId=${productId}&warehouseId=${warehouseId}`, { token });
  const stockRow = stockCheck.json?.data?.content?.[0] || null;
  const eventsSummary = await apiJson('/api/v1/events/summary', { token });

  const sortedReserve = [...sagaReserveLatencies].sort((a, b) => a - b);
  const sortedConfirm = [...fullConfirmLatencies].sort((a, b) => a - b);
  const verified = stages.every((stage) => stage.failed === 0)
    && createdOrders.length === 20 && readyOrders.length === 20 && fullConfirmLatencies.length === 10
    && contendCreated.length === 20 && reservedOrConfirmedCount === 10 && rejectedCount === 10 && unresolvedCount === 0
    && stockRow?.onHandQuantity === 110 && stockRow.reservedQuantity === 110 && stockRow.availableQuantity === 0
    && eventsSummary.ok;

  const report = {
    executedAt: new Date().toISOString(),
    gatewayUrl: GATEWAY,
    benchmarkRunTag: runTag,
    verified,
    stages,
    asyncSagaTimings: {
      ordersMeasured: sagaReserveLatencies.length,
      reserveConvergenceP50Ms: percentile(sortedReserve, 50),
      reserveConvergenceP95Ms: percentile(sortedReserve, 95),
      fullCaptureConfirmMeasured: fullConfirmLatencies.length,
      fullConfirmP50Ms: percentile(sortedConfirm, 50),
      fullConfirmP95Ms: percentile(sortedConfirm, 95),
    },
    stockContentionVerification: {
      initialSeededStock: INITIAL_STOCK,
      initial20SingleOrdersCreated: createdOrders.length,
      contending10UnitOrdersSent: contendItems.length,
      contendingOrdersAccepted: contendCreated.length,
      contendElapsedMs: Number(contendElapsed.toFixed(1)),
      contendOrdersReserved: reservedOrConfirmedCount,
      contendOrdersRejected: rejectedCount,
      contendOrdersUnresolved: unresolvedCount,
      finalOnHand: stockRow?.onHandQuantity ?? null,
      finalReserved: stockRow?.reservedQuantity ?? null,
      finalAvailable: stockRow?.availableQuantity ?? null,
      oversellDetected: stockRow ? (stockRow.availableQuantity < 0 || stockRow.onHandQuantity < stockRow.reservedQuantity) : null,
    },
    outboxAndDlqAfterBurst: eventsSummary.json?.data || null,
  };

  console.log(JSON.stringify(report, null, 2));
  if (!verified) process.exitCode = 1;
}

main().catch((err) => {
  console.error(err);
  process.exit(1);
});
