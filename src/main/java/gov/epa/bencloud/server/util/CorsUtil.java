package gov.epa.bencloud.server.util;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import spark.Request;
import spark.Response;

/**
 * Cross-Origin Resource Sharing (CORS) handling.
 *
 * Cross-origin access is restricted to an explicit allowlist of origins, read from
 * the {@code cors.allowed.origins} property or, if that is not set, the
 * {@code CORS_ALLOWED_ORIGINS} environment variable (comma-separated, e.g.
 * {@code http://localhost:8080}). Requests from any other origin receive no CORS
 * headers, so browsers will not expose the response to that origin.
 *
 * Same-origin requests (how the deployed BenCloudApp calls the API) are unaffected.
 */
public final class CorsUtil {

	private static final Logger log = LoggerFactory.getLogger(CorsUtil.class);

	public static final String ALLOWED_ORIGINS_PROPERTY = "cors.allowed.origins";
	public static final String ALLOWED_ORIGINS_ENV = "CORS_ALLOWED_ORIGINS";

	static final String ALLOWED_METHODS = "GET, POST, PUT, DELETE, OPTIONS";
	// uid / displayname / ismemberof: BenCloudApp sends these on every request (they stand
	// in for the WAM headers in local development). Only allowlisted origins get CORS
	// headers at all, and deployed environments configure none.
	static final String ALLOWED_HEADERS = "Content-Type, Accept, uid, displayname, ismemberof";
	static final String MAX_AGE_SECONDS = "600";

	private static volatile Set<String> allowedOrigins;

	private CorsUtil() {
	}

	/**
	 * Adds the CORS headers common to every response, preflight included. Call once per
	 * request (from a before-filter): Spark's {@code response.header} appends rather
	 * than replaces.
	 */
	public static void applyResponseHeaders(Request request, Response response) {
		response.header("Vary", "Origin");
		String origin = request.headers("Origin");
		if (isAllowedOrigin(origin, getAllowedOrigins())) {
			response.header("Access-Control-Allow-Origin", origin);
			// Let the UI read the JSON envelope marker on cross-origin (local dev) responses
			response.header("Access-Control-Expose-Headers", JsonEnvelopeUtil.HEADER);
		}
	}

	/**
	 * Adds the preflight-only headers to an OPTIONS response, in addition to those set
	 * by {@link #applyResponseHeaders}. Allowed methods and headers are fixed lists
	 * rather than echoes of what the caller requested.
	 */
	public static void applyPreflightHeaders(Request request, Response response) {
		String origin = request.headers("Origin");
		if (isAllowedOrigin(origin, getAllowedOrigins())) {
			response.header("Access-Control-Allow-Methods", ALLOWED_METHODS);
			response.header("Access-Control-Allow-Headers", ALLOWED_HEADERS);
			response.header("Access-Control-Max-Age", MAX_AGE_SECONDS);
		}
	}

	private static Set<String> getAllowedOrigins() {
		Set<String> origins = allowedOrigins;
		if (origins == null) {
			String raw = ApplicationUtil.getProperty(ALLOWED_ORIGINS_PROPERTY);
			if (raw == null || raw.isBlank()) {
				raw = System.getenv(ALLOWED_ORIGINS_ENV);
			}
			origins = parseAllowedOrigins(raw);
			if (origins.isEmpty()) {
				log.info("CORS: no allowed origins configured; cross-origin requests will be refused");
			} else {
				log.info("CORS: allowed origins {}", origins);
			}
			allowedOrigins = origins;
		}
		return origins;
	}

	/**
	 * Parses a comma-separated list of origins. Entries are trimmed, lower-cased and
	 * stripped of trailing slashes. A wildcard ({@code *}) is ignored.
	 */
	static Set<String> parseAllowedOrigins(String raw) {
		if (raw == null || raw.isBlank()) {
			return Collections.emptySet();
		}
		Set<String> origins = new LinkedHashSet<>();
		for (String entry : raw.split(",")) {
			String origin = normalize(entry);
			if (origin.isEmpty()) {
				continue;
			}
			if (origin.equals("*")) {
				log.warn("CORS: ignoring wildcard '*' in {}; list origins explicitly", ALLOWED_ORIGINS_PROPERTY);
				continue;
			}
			origins.add(origin);
		}
		return Collections.unmodifiableSet(origins);
	}

	static boolean isAllowedOrigin(String origin, Set<String> allowed) {
		if (origin == null || allowed.isEmpty()) {
			return false;
		}
		return allowed.contains(normalize(origin));
	}

	private static String normalize(String origin) {
		String o = origin.trim().toLowerCase(Locale.ROOT);
		while (o.endsWith("/")) {
			o = o.substring(0, o.length() - 1);
		}
		return o;
	}
}
