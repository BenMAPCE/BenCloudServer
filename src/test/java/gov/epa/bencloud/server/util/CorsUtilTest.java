package gov.epa.bencloud.server.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Set;

import org.junit.jupiter.api.Test;

class CorsUtilTest {

	@Test
	void parseHandlesNullAndBlank() {
		assertTrue(CorsUtil.parseAllowedOrigins(null).isEmpty());
		assertTrue(CorsUtil.parseAllowedOrigins("").isEmpty());
		assertTrue(CorsUtil.parseAllowedOrigins("  ,  ").isEmpty());
	}

	@Test
	void parseTrimsLowercasesAndStripsTrailingSlash() {
		Set<String> origins = CorsUtil.parseAllowedOrigins(" http://localhost:8080/ , HTTPS://App.Example.gov ");
		assertEquals(Set.of("http://localhost:8080", "https://app.example.gov"), origins);
	}

	@Test
	void parseIgnoresWildcard() {
		assertEquals(Set.of("http://localhost:8080"), CorsUtil.parseAllowedOrigins("*, http://localhost:8080"));
		assertTrue(CorsUtil.parseAllowedOrigins("*").isEmpty());
	}

	@Test
	void allowsOnlyListedOrigins() {
		Set<String> allowed = CorsUtil.parseAllowedOrigins("http://localhost:8080");
		assertTrue(CorsUtil.isAllowedOrigin("http://localhost:8080", allowed));
		assertTrue(CorsUtil.isAllowedOrigin("HTTP://LOCALHOST:8080/", allowed));
		assertFalse(CorsUtil.isAllowedOrigin("http://localhost:8081", allowed));
		assertFalse(CorsUtil.isAllowedOrigin("https://localhost:8080", allowed));
		assertFalse(CorsUtil.isAllowedOrigin("http://localhost:8080.evil.example", allowed));
		assertFalse(CorsUtil.isAllowedOrigin("null", allowed));
		assertFalse(CorsUtil.isAllowedOrigin(null, allowed));
	}

	@Test
	void emptyAllowlistRefusesEverything() {
		assertFalse(CorsUtil.isAllowedOrigin("http://localhost:8080", Set.of()));
	}
}
