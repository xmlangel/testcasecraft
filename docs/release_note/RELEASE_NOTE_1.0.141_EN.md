# Release Note - v1.0.141

## [1.0.141] - 2026-12-08

Written: 2026-12-08 12:55 KST

This release fixes three defects, including bulk test case deletion that reported success without deleting anything. Error responses now share one format across every API, and 500 error bodies carry a trace ID instead of the internal exception message. The rest is backend cleanup that does not change screen behavior.

### Highlights

#### Defect fixes

- Selecting several test cases and deleting them now actually deletes them. Previously the request reported success while deleting nothing. An item that cannot be deleted is rolled back on its own and listed in the response's `errors`.
- Bulk updates of Jira sync status no longer end in an error.
- The six test case imports (CSV, Excel, Google Sheets, standard CSV, standard Excel, JSON) now check project edit permission inside the server as well. Requests from the screens and the REST API were already blocked; calls that reach the service by other paths are now blocked too.

#### Unified error responses

- Error responses from every controller now contain four fields: `errorCode`, `message`, `timestamp` and `details`. Previously the shape varied by API: `{success:false, message}`, `{error, message}`, an empty body, or plain text.
- 500 error bodies no longer include the exception message. `message` holds a trace ID you can look up in the server log.
- A failed login returns the same body for an unknown user and a wrong password. Sign-up conflict responses no longer echo the request values.
- The login, sign-up and profile screens and the automation result version screen show only `message` from the error body, so error text no longer appears as raw JSON.
- Health checks, responses that deliberately absorb failures of external services (Jira, LLM, RAG, Google Sheets, SMTP), upload validation messages and the password change `errorCode` values keep their previous format.

#### Paths whose status code changed

Status codes on normal paths are unchanged. On the five paths below the service already raised the right error, but it was masked as 500.

| Path | Condition | Before | After |
|---|---|---|---|
| `POST /api/rag/documents/{id}/global-request` | Document not found in RAG | 500 | 404 |
| `GET /api/test-results-v2/filter/test-plans`, `.../test-executions` | No project permission | 500 | 403 |
| Bulk test execution result entry | No permission | 500 | 403 |
| Send verification mail | Unknown user | 500 | 404 |
| RAG orphan document cleanup | RAG disabled | 500 | 503 |

#### Backend cleanup (no behavior change)

- 137 console prints and `printStackTrace` calls now go through the logger and follow the server log settings (ICT-518).
- Translation seeds moved from 41 Java classes to 41 JSON files. The keys and values inserted at server start are the same as before (ICT-519).
- `TestCaseService`, `RagServiceImpl` and `TestResultReportService` were split into classes by responsibility, and the 20 places where controllers used repositories directly now go through services (ICT-521).
- Tests that pin the current behavior were added before each split. Backend tests grew from 950 to 1,322 with no failures.

### Upgrade notes

- No database schema or configuration changes.
- External integrations that parse error bodies (scripts, in-house clients) should read `message` and `errorCode`. The status codes and `message` read by the bundled mcp-server, Python client and agent are unchanged.
- The five paths in the table above return 404, 403 or 503 instead of 500.

### Related issues

- ICT-518, ICT-519, ICT-520, ICT-521, ICT-527
