# Release Note - v1.0.142

## [1.0.142] - 2026-12-15

Written: 2026-12-14 14:11 KST, last updated: 2026-12-15 23:47 KST

This release stops the state of an external Jira server from marking the testcasecraft container unhealthy. On the 1.0.141 production server, a burst of connection tests against unreachable Jira addresses left the container unhealthy for about four days. Starting with this version, Jira calls go out one at a time.

RAG chat now reads data only from the project you have open. Old RAG documents no longer remain after a test case is edited, deleted or moved. The profile has a new "My Projects" tab that searches test cases across several projects.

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

#### RAG chat (ICT-529)

- Chat reads data only from the project you have open. If you ask about another project, it does not look anything up, even if you have access, and tells you to open that project and ask there.
- Test cases can be found by creation date, author, tag, folder, last result, latest execution and contained text. If a question uses an unsupported condition such as priority, chat does not run the lookup and names the condition.
- The LLM no longer writes SQL. It only extracts conditions from the question, and the server builds the SQL with the project condition attached.
- Fixed an error bubble and a duplicated answer that appeared when "Auto-save Conversation" was off, even though the answer had arrived.

#### Test case RAG document cleanup (ICT-531)

- Editing or deleting a test case removes all of its old RAG documents. Previously only the first 1,000 documents were checked, so old ones piled up beyond that.
- Moving a test case or folder to another project removes the old documents and registers the cases again under the new project.
- Added the administrator API `POST /api/admin/rag/cleanup-testcase-documents` for documents that have already piled up. By default it only counts them; it deletes only with `dryRun=false`.

#### "My Projects" tab in the profile (ICT-530)

- Lists the projects you can see with their organization, your role and the number of test cases. Click a row to open the project.
- Searches test cases across projects by text, creation date, author and tag, with a count per project. Projects you cannot access are not searched.
- Works even when RAG is turned off.

### Upgrading

- Deploy app 1.0.142 and rag-service 1.0.14 together. A local `latest` tag is not refreshed automatically, so run `docker compose pull rag-service` first. With an older rag-service, old RAG documents are still looked up only in the first 1,000.
- Deploying does not remove old RAG documents that have already piled up. Check the count with the cleanup API above, then delete them with `dryRun=false`.

- No database schema changes.
- If your server `docker-compose.yml` sets its own `healthcheck`, change its URL to `/actuator/health/readiness` as well. Otherwise the Jira status keeps affecting container health.
- Images 1.0.141 and earlier do not have `/actuator/health/readiness`. Use the new compose file with images 1.0.142 or later.
- While an unreachable Jira address uses up the connect timeout (30 seconds by default), other Jira calls wait. If sync falls behind, raise `JIRA_CALL_MAX_CONCURRENT` to 2 or 3.

### Related PRs

- #253
- #255 (ICT-530)
- #256 (ICT-531)
- #257 (ICT-529)
