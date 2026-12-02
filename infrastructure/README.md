# OrderFlow Infrastructure

Phase 1 provisions isolated local infrastructure via `docker-compose.yml` at the repository root:

- **PostgreSQL 16 (`orderflow-postgres`)** on `127.0.0.1:5434` (container `5432`)
  - Initializes five isolated databases and least-privilege roles via `postgres/init-databases.sh`:
    - `orderflow_auth` (`orderflow_auth_user`)
    - `orderflow_orders` (`orderflow_order_user`)
    - `orderflow_inventory` (`orderflow_inventory_user`)
    - `orderflow_payments` (`orderflow_payment_user`)
    - `orderflow_notifications` (`orderflow_notification_user`)
- **Redis 7 (`orderflow-redis`)** on `127.0.0.1:6380` (container `6379`)
- **RabbitMQ 4 Management (`orderflow-rabbitmq`)** on `127.0.0.1:5673` (AMQP) and `127.0.0.1:15673` (Management UI), virtual host `orderflow`

All ports, Docker volumes (`orderflow_*`), and the bridge network (`orderflow-network`) are isolated from other local workloads such as NexusRAG.
