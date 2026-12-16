package gov.epa.bencloud.server.util;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import spark.Request;

/**
 * Host header validation, a defense against DNS rebinding.
 *
 * In a DNS rebinding attack, a hostname the attacker controls is re-pointed at this
 * server, so the victim's browser sends requests carrying the attacker's hostname in
 * the Host header. Rejecting any Host (or X-Forwarded-Host) that is not one of this
 * server's own names defeats that.
 *
 * Allowed hostnames come from the {@code allowed.hosts} property or, if that is not
 * set, the {@code ALLOWED_HOSTS} environment variable (comma-separated, ports
 * ignored). When neither is set, validation is disabled.
 *
 * A Host that is a bare IP address is always accepted: load balancer and Kubernetes
 * health checks address the pod by IP, and a rebinding attack needs a DNS name.
 */
public final class HostValidationUtil {

	private static final Logger log = LoggerFactory.getLogger(HostValidationUtil.class);

	public static final String ALLOWED_HOSTS_PROPERTY = "allowed.hosts";
	public static final String ALLOWED_HOSTS_ENV = "ALLOWED_HOSTS";

	private static final Pattern IPV4 = Pattern.compile(
			"^(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)(\\.(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)){3}$");
	private static final Pattern IPV6 = Pattern.compile("^[0-9a-f:.]*:[0-9a-f:.]*$");

	private static volatile Set<String> allowedHosts;

	private HostValidationUtil() {
	}

	/**
	 * @return true if the request's Host (and X-Forwarded-Host, if present) are
	 *         acceptable, or if validation is disabled.
	 */
	public static boolean isRequestAllowed(Request request) {
		Set<String> allowed = getAllowedHosts();
		if (allowed.isEmpty()) {
			return true;
		}
		String host = request.headers("Host");
		String forwardedHost = request.headers("X-Forwarded-Host");
		boolean ok = isAllowedHost(host, allowed, true) && isAllowedForwardedHost(forwardedHost, allowed);
		if (!ok) {
			log.warn("Rejected request with Host '{}', X-Forwarded-Host '{}'",
					sanitizeForLog(host), sanitizeForLog(forwardedHost));
		}
		return ok;
	}

	/**
	 * Reads and logs the configuration. Call once at startup.
	 */
	public static void logConfiguration() {
		Set<String> allowed = getAllowedHosts();
		if (allowed.isEmpty()) {
			log.warn("Host validation disabled: set {} (or {}) to this server's hostnames",
					ALLOWED_HOSTS_PROPERTY, ALLOWED_HOSTS_ENV);
		} else {
			log.info("Host validation enabled; allowed hosts {}", allowed);
		}
	}

	private static Set<String> getAllowedHosts() {
		Set<String> hosts = allowedHosts;
		if (hosts == null) {
			String raw = ApplicationUtil.getProperty(ALLOWED_HOSTS_PROPERTY);
			if (raw == null || raw.isBlank()) {
				raw = System.getenv(ALLOWED_HOSTS_ENV);
			}
			hosts = parseAllowedHosts(raw);
			allowedHosts = hosts;
		}
		return hosts;
	}

	/**
	 * Parses a comma-separated list of hostnames. Entries are trimmed, lower-cased and
	 * stripped of any port. A wildcard ({@code *}) is ignored.
	 */
	static Set<String> parseAllowedHosts(String raw) {
		if (raw == null || raw.isBlank()) {
			return Collections.emptySet();
		}
		Set<String> hosts = new LinkedHashSet<>();
		for (String entry : raw.split(",")) {
			String host = hostname(entry);
			if (host == null || host.isEmpty()) {
				continue;
			}
			if (host.equals("*")) {
				log.warn("Ignoring wildcard '*' in {}; list hostnames explicitly", ALLOWED_HOSTS_PROPERTY);
				continue;
			}
			hosts.add(host);
		}
		return Collections.unmodifiableSet(hosts);
	}

	/**
	 * @param allowIpLiteral accept a bare IP address even if not listed
	 */
	static boolean isAllowedHost(String hostHeader, Set<String> allowed, boolean allowIpLiteral) {
		String host = hostname(hostHeader);
		if (host == null || host.isEmpty()) {
			return false;
		}
		if (allowed.contains(host)) {
			return true;
		}
		return allowIpLiteral && isIpLiteral(host);
	}

	/**
	 * X-Forwarded-Host is optional, but every value in it must be an allowed hostname.
	 * It is client-supplied unless a proxy overwrites it, so IP literals get no
	 * exemption here.
	 */
	static boolean isAllowedForwardedHost(String header, Set<String> allowed) {
		if (header == null) {
			return true;
		}
		String[] values = header.split(",");
		if (values.length == 0) {
			return false;
		}
		for (String value : values) {
			if (!isAllowedHost(value, allowed, false)) {
				return false;
			}
		}
		return true;
	}

	/**
	 * @return the lower-cased hostname from a Host-style value, without port or IPv6
	 *         brackets; null if the value is malformed.
	 */
	static String hostname(String value) {
		if (value == null) {
			return null;
		}
		String v = value.trim().toLowerCase(Locale.ROOT);
		if (v.startsWith("[")) {
			int end = v.indexOf(']');
			if (end < 0) {
				return null;
			}
			String rest = v.substring(end + 1);
			if (!rest.isEmpty() && !rest.matches(":\\d{1,5}")) {
				return null;
			}
			return v.substring(1, end);
		}
		int colon = v.indexOf(':');
		if (colon >= 0) {
			if (v.indexOf(':', colon + 1) >= 0 || !v.substring(colon + 1).matches("\\d{1,5}")) {
				return null;
			}
			v = v.substring(0, colon);
		}
		while (v.endsWith(".")) {
			v = v.substring(0, v.length() - 1);
		}
		return v;
	}

	static boolean isIpLiteral(String host) {
		return IPV4.matcher(host).matches() || IPV6.matcher(host).matches();
	}

	private static String sanitizeForLog(String value) {
		if (value == null) {
			return null;
		}
		String v = value.replaceAll("[\\r\\n\\t]", "_");
		return v.length() > 200 ? v.substring(0, 200) + "..." : v;
	}
}
