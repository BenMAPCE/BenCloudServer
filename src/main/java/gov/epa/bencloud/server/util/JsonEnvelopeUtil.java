package gov.epa.bencloud.server.util;

import java.io.IOException;
import java.io.Writer;

import spark.Request;
import spark.Response;

/**
 * JSON hijacking defense: GET responses never have a bare JSON array at the top level.
 *
 * A top-level array is valid JavaScript, so in old browsers a malicious page could load
 * it with a script tag (sending the victim's cookies) and read it. Wrapping the array
 * in an object, {@code {"data": [...]}}, makes the response invalid as a script.
 *
 * Wrapped responses carry the {@value #HEADER} header so BenCloudApp can unwrap them
 * in one place (a global axios response interceptor) without changing its call sites.
 *
 * Routes that return a String are wrapped by {@link #wrapArrayBody} in an after-filter.
 * Routes that stream JSON straight to the response writer must use
 * {@link #startStreamedArray} / {@link #endStreamedArray} instead.
 */
public final class JsonEnvelopeUtil {

	public static final String HEADER = "X-Json-Envelope";
	public static final String HEADER_VALUE = "data";

	static final String PREFIX = "{\"data\":";
	static final String SUFFIX = "}";

	private JsonEnvelopeUtil() {
	}

	/**
	 * After-filter: wraps a GET response body that is a top-level JSON array.
	 */
	public static void wrapArrayBody(Request request, Response response) {
		if (!"GET".equalsIgnoreCase(request.requestMethod())) {
			return;
		}
		String contentType = response.type();
		if (contentType != null && !contentType.toLowerCase().contains("json")) {
			return;
		}
		String wrapped = wrapIfArray(response.body());
		if (wrapped != null) {
			response.body(wrapped);
			response.header(HEADER, HEADER_VALUE);
		}
	}

	/**
	 * @return the body wrapped as {"data": body} if it is a top-level JSON array,
	 *         otherwise null
	 */
	static String wrapIfArray(String body) {
		if (body == null) {
			return null;
		}
		for (int i = 0; i < body.length(); i++) {
			char c = body.charAt(i);
			if (c == '[') {
				return PREFIX + body + SUFFIX;
			}
			if (!Character.isWhitespace(c) && c != '﻿') {
				return null;
			}
		}
		return null;
	}

	/**
	 * For routes that stream a JSON array to the response writer: sets the header and
	 * writes the envelope's opening. Call before writing the array; call
	 * {@link #endStreamedArray} after.
	 */
	public static void startStreamedArray(Response response, Writer writer) throws IOException {
		response.header(HEADER, HEADER_VALUE);
		writer.write(PREFIX);
	}

	public static void endStreamedArray(Writer writer) throws IOException {
		writer.write(SUFFIX);
	}
}
