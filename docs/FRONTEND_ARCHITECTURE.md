# OrderFlow Enterprise Frontend Architecture

Phase 8 builds on the React 18, TypeScript, Vite, React Router, and Tailwind codebase. Existing Java services, routes, schemas, authorization rules, and session protocols remain in use.

## Workspace and access

`App.tsx` loads the sign-in screen and authenticated layout directly. Each protected workspace is its own lazy route. Route guards use `MODULE_ALLOWED_ROLES`. Shared navigation and command results use the same policy. Controls retain the more specific mutation checks for orders, inventory, reservations, payments, event replay, and incident recovery. Backend authorization governs every API request.

The command palette searches authorized destinations and can request up to five orders for an order-number query. It shows order references and statuses. The notification center uses the existing event-workspace access policy and fetches recent records on open. The existing notification history remains available.

## Data flow

- **Session and transport.** `AuthContext` manages in-memory access tokens and HttpOnly session refresh. `platformApi` shares identical concurrent authenticated GET requests while they are pending. It scopes sharing to the token and request path, clears entries after completion, and leaves mutation or individually cancellable requests independent.
- **Cancellable resources.** `useResource` owns an abort controller per query and refresh generation. Late responses cannot replace current results. The overview loads health, inventory, order distribution, and activity independently. Payment, event, and incident sections fetch only when the current roles permit them.
- **Bounded list reads.** Orders and payments fetch 12 rows at a time with server-side search, status and recovery filters, and sorting. The search term debounces for 250 ms. Event feeds and incidents fetch 20 rows. Saga detail, incident diagnostics, and notification history load when selected.
- **Reliability probes.** Incident filtering fetches only the incident page. The resilience snapshot runs when the diagnostics tab opens or is refreshed. The overview uses the normal health endpoint and loads other sections independently.
- **CSV.** Order export is limited to the existing Order mutation roles. Payment export is limited to the existing Payment mutation roles. It exports the rendered page from allowlisted fields, omits email and token references, quotes CSV fields, and prefixes formula-like string values.

## Currency and reporting

The overview uses exact returned totals and counts. When named order status counts leave a positive remainder, the chart labels it Other order states. The payment panel shows captured-status and refund-record counts. Monetary values in payment and refund views retain their row currency. The overview avoids mixing monetary amounts across currencies.

## Verification

Run `npm test`, `npx --no-install tsc -b --noEmit`, `npm run lint`, and `npm run build` from `frontend/`. The live checks in the Phase 8 report cover real API reads, role access, viewport behavior, operator actions, and error feedback against isolated fixtures.
