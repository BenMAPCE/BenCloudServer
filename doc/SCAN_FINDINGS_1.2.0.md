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
| 1 | CORS misconfiguration | Medium | 2 | Real | Fixed |
| 2 | DNS rebinding (no Host header validation) | Medium | 1 | Real | Fixed; allowlist set for dev, stage and prod |
| 3 | JSON hijacking (top-level JSON arrays on GET) | Medium | 15 | Real | Fixed (server + BenCloudApp; deploy UI first) |
| 4 | Personally identifiable information exposed | High | 8 | Partly real (user IDs); demographic and author fields are false positives | Fixed (user IDs); false positives documented |
| 5 | SQL injection via `Via` header | High | 2 | Likely false positive | Write-up below; slow response trimmed |
| 6 | Shellshock via `accept` / `via` headers | High | 3 | Likely false positive | Write-up below; slow response trimmed |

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

**Mitigating factor.** The Kubernetes ingress (nginx at scan time, ALB since
November 2026) only routes requests whose Host matches the environment's hostname.
However, `X-Forwarded-Host` is passed through, and the embedded Jetty server uses it
in place of Host.

**Fix.** `HostValidationUtil` returns 400 when `Host` or `X-Forwarded-Host` is not in
the allowlist from `allowed.hosts` (property) or `ALLOWED_HOSTS` (env var). A bare IP
address in `Host` is accepted because load balancer and Kubernetes health checks
address the pod by IP, and a rebinding attack needs a DNS name. The check is disabled
when no allowlist is configured, so each deployed environment must set
`ALLOWED_HOSTS` to its hostname(s), including any public hostname the WAM proxy
forwards in `X-Forwarded-Host`.

| Environment | Where it is set | Allowed hosts |
|---|---|---|
| dev | `ALLOWED_HOSTS` env var in `k8s/bencloud-dev-server.yml` | `dev.bencloud-dev.aws.epa.gov,benmapdev.epa.gov` |
| stage and prod | `allowed.hosts`, appended to `bencloud-server.properties` by the `build_stage_jars` CI job from `STAGE_PROD_ALLOWED_HOSTS` | `stg.bencloud-stage.aws.epa.gov,benmapstg.epa.gov,prd.bencloud-prod.aws.epa.gov,benmap.epa.gov` |

Stage images are promoted to prod by a separate deploy-only repo with its own
manifests, so the stage/prod list is baked into the image rather than set in a
manifest. If prod's ingress hostname or public hostname changes, update
`STAGE_PROD_ALLOWED_HOSTS` or every prod request will be rejected with a 400.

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

**Fix.** Every GET response that is a top-level JSON array is now returned as
`{"data": [...]}` with an `X-Json-Envelope: data` header. This covers the 15 flagged
endpoints plus 9 more that also returned arrays: `/grid-definitions-info`,
`/grid-definitions/{id}/contents`, `/health-effect-groups`, `/exposure-function-groups/{ids}`,
`/incidence-dataset-years`, `/health-impact-result-datasets`,
`/health-impact-result-datasets/{id}`, `/health-impact-result-datasets/{id}/contents`,
and `/valuation-result-datasets`.

- `JsonEnvelopeUtil.wrapArrayBody` runs as an after-filter in `BenCloudServer` and wraps
  String responses (GET only, JSON or unset content type).
- The three streamed `.../contents` endpoints (HIF, valuation, exposure) write the
  envelope themselves with `startStreamedArray` / `endStreamedArray`.
- `getSelectedHifGroups` and `getSelectedExposureGroups` return their JSON as a String so
  the after-filter can wrap it.
- CORS exposes `X-Json-Envelope` to allowlisted origins (local development).

**BenCloudApp.** A global axios response interceptor in `src/boot/axios.js` unwraps
responses carrying the header, so no call site changes. It passes other responses
through unchanged, so the UI change works against both the old and new server.

**Deploy order.** Deploy the BenCloudApp change before (or together with) this server
change. A new server with an old UI breaks every list in the UI.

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

**Analysis.** Two kinds of data match the scanner's description:

1. **Owner user IDs (real).** Six of the endpoints returned `user_id` (a WAM user ID)
   for records shared by other users: both air-quality endpoints, both HIF function
   endpoints, valuation functions, and batch-task-config (inside the embedded
   `hifRecord` / `vfRecord` maps).
2. **Demographic categories and study authors (false positive).** Two of the flagged
   endpoints return no user information at all:
   `/api/exposure-result-datasets/{id}/contents` (grid cells, race / ethnicity /
   gender group names, air-quality values, population counts) and
   `/api/health-impact-function-groups/{id}` (function definitions built field by
   field, with no `user_id`). What all eight endpoints have in common is
   `race`, `ethnicity`, `gender` and/or `author` fields. These are population-level
   categories describing subgroups in modeled results, and the authors of published
   epidemiology studies. Neither identifies a BenMAP user or any individual.

**Fix.** `UserIdUtil` applies one rule to every response field that carries a
record owner's user ID (`user_id`, `task_user_id`, `batch_task_user_id`): it is
returned only to the owner and to admins, and is null for everyone else. This
matches the UI, which only shows the owner column in the admin "Show all" view.
Applied to:

- `/api/air-quality-data`, `/api/air-quality-data-by-metric`
- `/api/health-impact-functions`, `/api/health-impact-functions/{id}`
- `/api/valuation-functions`
- `/api/batch-task-config` (`hifRecord` and `vfRecord` maps)
- `/api/health-impact-result-datasets`, `/api/valuation-result-datasets`
- Task lists (`/api/batch-tasks/pending`, `/api/batch-tasks/completed`, batch task
  scenarios). These already only return the caller's own batches unless an admin
  asks for "Show all"; the helper is applied as defense in depth.

The demographic and author fields are unchanged and should be recorded as false
positives.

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

Both endpoints now return explicit columns without `task_log` and with other users'
`user_id` masked, which should also remove the timing signal. (Neither is used by
BenCloudApp.)

## 6. Shellshock via `accept` / `via` headers — High (3)

Endpoints: `/api/health-impact-result-datasets` (`accept`, `via`),
`/api/valuation-result-datasets` (`accept`).

**Assessment: likely false positive.** The server is a Java (SparkJava/Jetty)
application. No request data is passed to bash, CGI or environment variables. This
is the same pair of slow endpoints as finding 5, which points to the same timing
artifact.

## Related issues found during remediation (not from the scan)

Found while fixing finding 4. Not yet fixed.

| Endpoint | Issue | Proposed fix |
|---|---|---|
| `GET /api/health-impact-functions/{id}` (`HIFApi.getHealthImpactFunction`) | No sharing check: any user can fetch another user's private health impact function by ID. | Add the standard filter (`SHARE_SCOPE = SHARING_ALL` or `USER_ID = caller`, admins exempt) and return 404 otherwise. |
| `GET /api/valuation-functions` (`ValuationApi.getAllValuationFunctions`) | Returns every non-archived valuation function, including other users' private ones. | Add the same filter to the query. |

The owner's `user_id` is already masked in both responses; the function definitions
themselves are still visible. Before adding the filters, confirm that BenCloudApp never
needs to load a private function through another user's shared result (for example,
when viewing a shared result's function details).

### Also found (not from the scan)

- **`/api/valuation-functions-by-health-effect` returns 500 when `sortBy` is omitted.**
  The default sort is on `name`, which is ambiguous in the query's join. BenCloudApp
  always sends `sortBy`, so the UI is unaffected.
- **BenCloudApp sets `uid`, `displayname` and `ismemberof` request headers in every
  build** (`src/boot/axios.js`: `test@test.com` / `BenMAP_Users`). **Resolved, no
  change needed:** confirmed (December 2026) that EPA's WAM proxy replaces the `uid`
  and `ismemberof` headers, so browser-supplied values never reach the API in
  deployed environments.
