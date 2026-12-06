export interface NavItemConfig {
  id: string;
  label: string;
  path: string;
  section: 'Operations' | 'Platform & Governance';
  plannedPhase: string;
  ownerService: string;
  description: string;
  plannedCapabilities: string[];
}

export const NAV_ITEMS: NavItemConfig[] = [
  {
    id: 'overview',
    label: 'Overview',
    path: '/',
    section: 'Operations',
    plannedPhase: 'Phase 1 (Active)',
    ownerService: 'api-gateway',
    description: 'Live platform health, service topology, and infrastructure readiness across OrderFlow services.',
    plannedCapabilities: [
      'Real-time Actuator health aggregation via API Gateway',
      'Service port, active profile, and infrastructure mode visibility',
      'Honest phase readiness indicators without synthetic business metrics',
    ],
  },
  {
    id: 'orders',
    label: 'Orders',
    path: '/orders',
    section: 'Operations',
    plannedPhase: 'Phase 4 (Active)',
    ownerService: 'order-service (:8082)',
    description: 'Enterprise order processing, multi-warehouse allocation, state timeline, and failure recovery.',
    plannedCapabilities: [
      'Server-validated multi-item order creation with idempotency keys',
      'Explicit order state machine with compensating release and cancellation',
      'Order timeline, operation intents, and restart-safe recovery visibility',
    ],
  },
  {
    id: 'inventory',
    label: 'Inventory',
    path: '/inventory',
    section: 'Operations',
    plannedPhase: 'Phase 3 (Active)',
    ownerService: 'inventory-service (:8083)',
    description: 'Real-time SKU catalog, multi-warehouse stock balances, reservations, and movement history.',
    plannedCapabilities: [
      'Product catalog, categories, unit pricing, and reorder thresholds',
      'On-hand, reserved, and available stock balances with pessimistic locking',
      'Stock receiving, adjustments, atomic transfers, and TTL reservations',
    ],
  },
  {
    id: 'warehouses',
    label: 'Warehouses',
    path: '/warehouses',
    section: 'Operations',
    plannedPhase: 'Phase 3 (Active)',
    ownerService: 'inventory-service (:8083)',
    description: 'Multi-warehouse fulfillment topology, capacity tracking, and location stock control.',
    plannedCapabilities: [
      'Warehouse directory, status lifecycle, and capacity controls',
      'Per-warehouse product inventory balances and low-stock monitoring',
      'Reservation-safe warehouse deactivation guards',
    ],
  },
  {
    id: 'payments',
    label: 'Payments',
    path: '/payments',
    section: 'Operations',
    plannedPhase: 'Phase 5 (Active)',
    ownerService: 'payment-service (:8084)',
    description: 'Simulated payment authorization, capture, refunds, and compensation recovery.',
    plannedCapabilities: [
      'Deterministic simulated payment gateway outcomes',
      'Idempotent payment intent tracking (no duplicate charges)',
      'Automated refund compensation and partial/full refund ledger',
    ],
  },
  {
    id: 'transactions',
    label: 'Transactions',
    path: '/transactions',
    section: 'Operations',
    plannedPhase: 'Phase 5 (Active)',
    ownerService: 'payment-service (:8084)',
    description: 'Immutable append-only financial transaction ledger across authorizations, captures, voids, and refunds.',
    plannedCapabilities: [
      'Append-only financial transaction trace by payment, order, and correlation ID',
      'Provider reference & outcome inspection',
      'Refund & compensation settlement history',
    ],
  },
  {
    id: 'events',
    label: 'Event Monitor',
    path: '/events',
    section: 'Platform & Governance',
    plannedPhase: 'Phase 6 (Active)',
    ownerService: 'RabbitMQ + order/notification',
    description: 'Distributed Saga executions, transactional outbox/inbox lag, DLQ inspection, and notification delivery.',
    plannedCapabilities: [
      'Persistent Saga workflow timeline, step & compensation inspection',
      'Pending/failed outbox retry tracking and audited DLQ replay controls',
      'Event-driven in-app & simulated email notification history',
    ],
  },
  {
    id: 'incidents',
    label: 'Incidents',
    path: '/incidents',
    section: 'Platform & Governance',
    plannedPhase: 'Phase 7 (Active)',
    ownerService: 'order-service / all services',
    description: 'Persistent operational incident registry, Resilience4j circuit breaker telemetry, and audited recovery.',
    plannedCapabilities: [
      'Deduplicated incidents from circuit breakers, DLQ exhaustion, and stuck Sagas',
      'Live Resilience4j circuit breaker and semaphore bulkhead states across services',
      'Guarded replay of outbox, DLQ, and exhausted compensations with audit trail',
    ],
  },
  {
    id: 'monitoring',
    label: 'Monitoring',
    path: '/monitoring',
    section: 'Platform & Governance',
    plannedPhase: 'Phase 9',
    ownerService: 'api-gateway',
    description: 'Live service health and access to OrderFlow Grafana dashboards.',
    plannedCapabilities: ['Service availability and health probe latency', 'Grafana availability and dashboard access'],
  },
  {
    id: 'audit-logs',
    label: 'Audit Logs',
    path: '/audit-logs',
    section: 'Platform & Governance',
    plannedPhase: 'Phase 2 & Phase 6',
    ownerService: 'auth-service / all services',
    description: 'Immutable administrative, security, and state-transition audit trails.',
    plannedCapabilities: [
      'Actor, role, timestamp, and correlation ID attribution',
      'Security login, token revocation, and RBAC change records',
      'Order and inventory mutation audit history',
    ],
  },
  {
    id: 'users-roles',
    label: 'Users & Roles',
    path: '/users-roles',
    section: 'Platform & Governance',
    plannedPhase: 'Phase 2 (Active)',
    ownerService: 'auth-service (:8081)',
    description: 'Identity directory, RBAC role assignments, and JWT session management.',
    plannedCapabilities: [
      'Role-based access control (ADMIN, OPERATOR, WAREHOUSE_MANAGER, AUDITOR)',
      'JWT access/refresh token lifecycle and Redis revocation',
      'Service principal and operator provisioning',
    ],
  },
  {
    id: 'settings',
    label: 'Settings',
    path: '/settings',
    section: 'Platform & Governance',
    plannedPhase: 'Phase 1 (Active)',
    ownerService: 'api-gateway / frontend',
    description: 'Runtime endpoint configuration, isolated port map, and live gateway diagnostics.',
    plannedCapabilities: [
      'Configured API Gateway base URL and CORS origin inspection',
      'Isolated service & infrastructure port assignments',
      'Live connectivity diagnostics',
    ],
  },
];

export interface RegisteredServiceSpec {
  serviceId: string;
  displayName: string;
  port: number;
  database: string;
  brokerUsage: string;
  role: string;
}

export const REGISTERED_SERVICES: RegisteredServiceSpec[] = [
  {
    serviceId: 'api-gateway',
    displayName: 'API Gateway',
    port: 8080,
    database: 'Stateless (None)',
    brokerUsage: 'Edge HTTP / Health Probe',
    role: 'Spring Cloud Gateway routing, correlation ID injection, CORS, health aggregation',
  },
  {
    serviceId: 'auth-service',
    displayName: 'Auth Service',
    port: 8081,
    database: 'orderflow_auth (:5434)',
    brokerUsage: 'Redis (:6380)',
    role: 'JWT authentication, RBAC roles, token revocation',
  },
  {
    serviceId: 'order-service',
    displayName: 'Order Service',
    port: 8082,
    database: 'orderflow_orders (:5434)',
    brokerUsage: 'Redis + RabbitMQ',
    role: 'Order lifecycle, Saga orchestration, transactional outbox',
  },
  {
    serviceId: 'inventory-service',
    displayName: 'Inventory Service',
    port: 8083,
    database: 'orderflow_inventory (:5434)',
    brokerUsage: 'Redis + RabbitMQ',
    role: 'Multi-warehouse stock, pessimistic/optimistic reservation locking',
  },
  {
    serviceId: 'payment-service',
    displayName: 'Payment Service',
    port: 8084,
    database: 'orderflow_payments (:5434)',
    brokerUsage: 'RabbitMQ (:5673)',
    role: 'Simulated payment authorization, idempotency, refund compensation',
  },
  {
    serviceId: 'notification-service',
    displayName: 'Notification Service',
    port: 8085,
    database: 'orderflow_notifications (:5434)',
    brokerUsage: 'RabbitMQ (:5673)',
    role: 'Operational alerts, delivery audit, dead-letter consumer',
  },
];

export const INFRASTRUCTURE_ENDPOINTS = [
  { name: 'PostgreSQL 16 (5 Isolated DBs)', endpoint: '127.0.0.1:5434', containerPort: '5432', volume: 'orderflow_postgres_data' },
  { name: 'Redis 7 Cache & Locks', endpoint: '127.0.0.1:6380', containerPort: '6379', volume: 'orderflow_redis_data' },
  { name: 'RabbitMQ 4 AMQP Broker', endpoint: '127.0.0.1:5673', containerPort: '5672', volume: 'orderflow_rabbitmq_data' },
  { name: 'RabbitMQ Management Console', endpoint: 'http://127.0.0.1:15673', containerPort: '15672', volume: 'orderflow_rabbitmq_data' },
];
