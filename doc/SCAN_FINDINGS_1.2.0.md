# Security Scan Findings — Release 1.2.0 (July 2026)

Source: GitLab API Security (DAST) scan of the staging environment
(`stg.bencloud-stage.aws.epa.gov`), delivered as
`BenMAP_July_2026_Release_1.2.0_Scan_Results.xlsx`. 31 findings in total.

The scan export contains only the scanner's generic descriptions. It does **not**
include the request/response evidence for each finding. Request the raw GitLab
report (it normally includes matched values and timing data) before closing out
the PII, SQL injection and Shellshock items.

Related: `CODE_REVIEW_FINDINGS.md` (earlier code review; CORS overlaps with item #38).

## Summary

| # | Finding | Severity | Count | Assessment | Status |
|---|---|---|---|---|---|
| 1 | CORS misconfiguration | Medium | 2 | Real | In progress |
| 2 | DNS rebinding (no Host header validation) | Medium | 1 | Real | Open |
| 3 | JSON hijacking (top-level JSON arrays on GET) | Medium | 15 | Real | Open (needs BenCloudApp change) |
| 4 | Personally identifiable information exposed | High | 8 | Probably real (evidence needed) | Open |
| 5 | SQL injection via `Via` header | High | 2 | Likely false positive | Open (needs write-up) |
| 6 | Shellshock via `accept` / `via` headers | High | 3 | Likely false positive | Open (needs write-up) |

## 1. CORS misconfiguration — Medium (2)

Endpoint: `GET /api/grid-definitions` (applies to every route).

**Cause.** `BenCloudServer` sent `Access-Control-Allow-Origin: *` on every response,
and the `OPTIONS` handler echoed back whatever `Access-Control-Request-Method` and
`Access-Control-Request-Headers` the caller asked for. No `Access-Control-Max-Age`
was set.

**Fix.** Cross-origin access is restricted to an explicit allowlist from
`cors.allowed.origins` (property) or `CORS_ALLOWED_ORIGINS` (env var). An unlisted
origin gets no CORS headers. Allowed methods and headers are fixed lists,
`Vary: Origin` is always sent, and `Access-Control-Max-Age` is 600 seconds.

Deployed BenCloudApp environments call the API from the same origin
(`API_SERVER` is empty in `.quasar.env.json` for test/staging/production), so they
need no allowlist entry. Local development (`quasar dev` on `http://localhost:8080`
against `http://localhost:4567`) and the `iecdev` / `globalozone` UI builds are
cross-origin and must be listed.

## 2. DNS rebinding — Medium (1)

Endpoint: `GET /api/grid-definitions` (applies to every route).

**Cause.** The server never validates the `Host` header.

**Proposed fix.** Return 400 when `Host` (or `X-Forwarded-Host` when behind the ALB)
is not in a configured allowlist of hostnames for the environment.

## 3. JSON hijacking — Medium (15)

**Cause.** These GET endpoints return a bare top-level JSON array:

- `/api/air-quality-group-names`
- `/api/exposure-function-groups`
- `/api/exposure-result-datasets/{id}/contents`
- `/api/grid-definitions`
- `/api/health-impact-function-groups`
- `/api/health-impact-function-groups/{id}`
- `/api/health-impact-functions/{id}`
- `/api/incidence`
- `/api/pollutants`
- `/api/population`
- `/api/prevalence`
- `/api/task-configs`
- `/api/valuation-functions`
- `/api/valuation-result-datasets/{id}`
- `/api/valuation-result-datasets/{id}/contents`

**Proposed fix.** Wrap responses in an object (for example `{"data": [...]}`). This
is a breaking API change: BenCloudApp must be updated in the same release. Modern
browsers already block the classic array-constructor attack, but scanners
generally only clear the finding when the response is wrapped.

## 4. Personally identifiable information exposed — High (8)

Endpoints:

- `/api/air-quality-data`
- `/api/air-quality-data-by-metric`
- `/api/batch-task-config`
- `/api/exposure-result-datasets/{id}/contents`
- `/api/health-impact-function-groups/{id}`
- `/api/health-impact-functions`
- `/api/health-impact-functions/{id}`
- `/api/valuation-functions`

**Likely cause (unconfirmed without evidence).** Responses include `user_id` values
(WAM user IDs) for other users' shared records. Examples:
`AirQualityApi` (`AIR_QUALITY_LAYER.USER_ID`), the HIF and valuation function lists,
and `task_user_id` / `batch_task_user_id` in `TaskApi`. Some endpoints also use
`select(asterisk())`, which returns every column, including `TASK_LOG` JSON.

**Proposed fix.** Remove or mask other users' `user_id` in responses (return an
`is_owner` flag if the UI needs one), and replace `asterisk()` projections with
explicit column lists.

## 5. SQL injection via `Via` header — High (2)

Endpoints: `/api/health-impact-result-datasets`, `/api/valuation-result-datasets`.

The scanner appended MySQL `sleep(10)` payloads to the `Via` header.

**Assessment: likely false positive.**

- The application never reads the `Via` header.
- These queries are built with jOOQ using bound parameters.
- The database is PostgreSQL, which has no `sleep()` function.
- Both endpoints return every column (including the large `TASK_LOG` JSON) for every
  visible dataset, so response times are naturally slow and variable. A blind
  timing test will misread that as injection.

Trimming these endpoints' columns (finding 4) should also remove the timing signal.

## 6. Shellshock via `accept` / `via` headers — High (3)

Endpoints: `/api/health-impact-result-datasets` (`accept`, `via`),
`/api/valuation-result-datasets` (`accept`).

**Assessment: likely false positive.** The server is a Java (SparkJava/Jetty)
application. No request data is passed to bash, CGI or environment variables. This
is the same pair of slow endpoints as finding 5, which points to the same timing
artifact.
