# Test coverage report

Java percentages use the sum of the final JaCoCo module report counters. Each module report measures its own test JVM. Callers in other modules can exercise shared classes without contributing to the reported shared-module percentage. Frontend percentages use the Node test runner’s coverage of the loaded production modules, excluding the test files. Browser execution does not feed into those percentages.

| Java module | Line coverage | Branch coverage |
| --- | ---: | ---: |
| Common Contract | 79.20% (179/226) | 77.30% (109/141) |
| Common Web | 32.61% (314/963) | 21.43% (66/308) |
| Gateway | 79.52% (427/537) | 37.06% (73/197) |
| Auth | 89.75% (876/976) | 54.72% (139/254) |
| Order | 66.81% (2,512/3,760) | 41.02% (614/1,497) |
| Inventory | 78.90% (1,204/1,526) | 50.52% (245/485) |
| Payment | 71.14% (1,585/2,228) | 40.29% (303/752) |
| Notification | 66.67% (136/204) | 22.50% (9/40) |
| **Total** | **69.41% (7,233/10,420)** | **42.41% (1,558/3,674)** |

The frontend V8 run measured **97.46% lines** and **100.00% branches** in the loaded logic modules. The result covers permissions, payment actions, search, metrics formatting, filters, recovery form validation, and theme selection.

## Coverage boundaries

The Java suite exercises real PostgreSQL constraints, RabbitMQ deliveries, business transitions, and security boundaries. Common Web still has substantial gaps in its own messaging, resilience, and metrics tests. Notification branch coverage remains low, including alternate delivery and error paths. Order and Payment still have material branch gaps across their recovery state machines even though the key success, duplicate, concurrency, and compensation cases ran. Full React component, browser rendering, and network fault coverage require browser-level instrumentation to measure.
