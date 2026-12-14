# Release Note - v1.0.142

## [1.0.142] - 2026-12-14

Written: 2026-12-14 14:11 KST

This release stops the state of an external Jira server from marking the testcasecraft container unhealthy. On the 1.0.141 production server, a burst of connection tests against unreachable Jira addresses left the container unhealthy for about four days. Starting with this version, Jira calls go out one at a time.

### Highlights

#### Container health check

- The Docker health check now probes `/actuator/health/readiness` instead of `/actuator/health`. Readiness covers only application readiness and the database connection, so the container stays healthy even when an external service such as Jira does not respond.
- The full `/actuator/health` still includes the Jira integration status. Administrators can keep checking it there.

#### Jira integration status

- Connection tests run from the Jira settings screen with a typed-in address are no longer counted in the Jira integration status. A mistyped address no longer turns the production Jira integration DOWN. Periodic checks with saved settings are still counted.
- A single error no longer turns the Jira integration status DOWN immediately. The status is now decided by success rate only (DOWN above 20 calls with under 70% success; recovered above 10 calls with 90% or more).

#### Sequential Jira calls

- Jira calls from connection tests, the sync scheduler and batch processing are sent one at a time by default. Previously every request called Jira immediately, so calls could pile up (115 in one hour on the 1.0.141 production server).
- A call that waits more than 30 seconds for its turn is not sent and fails as a network error.
- Both values can be changed with environment variables.

| Environment variable | Default | Meaning |
|---|---|---|
| `JIRA_CALL_MAX_CONCURRENT` | 1 | Number of Jira calls allowed at the same time |
| `JIRA_CALL_QUEUE_TIMEOUT_MS` | 30000 | Maximum wait for a turn (ms) |

### Upgrading

- No database schema changes.
- If your server `docker-compose.yml` sets its own `healthcheck`, change its URL to `/actuator/health/readiness` as well. Otherwise the Jira status keeps affecting container health.
- Images 1.0.141 and earlier do not have `/actuator/health/readiness`. Use the new compose file with images 1.0.142 or later.
- While an unreachable Jira address uses up the connect timeout (30 seconds by default), other Jira calls wait. If sync falls behind, raise `JIRA_CALL_MAX_CONCURRENT` to 2 or 3.

### Related PR

- #253
