package gov.epa.bencloud.server.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Set;

import org.junit.jupiter.api.Test;

class HostValidationUtilTest {

	private static final Set<String> ALLOWED =
			HostValidationUtil.parseAllowedHosts("stg.bencloud-stage.aws.epa.gov, localhost");

	@Test
	void parseHandlesNullBlankWildcardAndPorts() {
		assertTrue(HostValidationUtil.parseAllowedHosts(null).isEmpty());
		assertTrue(HostValidationUtil.parseAllowedHosts(" , ").isEmpty());
		assertTrue(HostValidationUtil.parseAllowedHosts("*").isEmpty());
		assertEquals(Set.of("app.example.gov", "localhost"),
				HostValidationUtil.parseAllowedHosts(" App.Example.GOV:443 ,localhost:4567,*"));
	}

	@Test
	void hostnameStripsPortBracketsAndTrailingDot() {
		assertEquals("app.example.gov", HostValidationUtil.hostname("App.Example.gov:443"));
		assertEquals("app.example.gov", HostValidationUtil.hostname("app.example.gov."));
		assertEquals("::1", HostValidationUtil.hostname("[::1]:4567"));
		assertEquals("10.0.0.5", HostValidationUtil.hostname("10.0.0.5:4567"));
		assertNull(HostValidationUtil.hostname("[::1"));
		assertNull(HostValidationUtil.hostname("host:notaport"));
		assertNull(HostValidationUtil.hostname("a:1:2"));
		assertNull(HostValidationUtil.hostname(null));
	}

	@Test
	void hostMustBeListedOrAnIpAddress() {
		assertTrue(HostValidationUtil.isAllowedHost("stg.bencloud-stage.aws.epa.gov", ALLOWED, true));
		assertTrue(HostValidationUtil.isAllowedHost("STG.bencloud-stage.aws.epa.gov:443", ALLOWED, true));
		assertTrue(HostValidationUtil.isAllowedHost("localhost:4567", ALLOWED, true));
		// Health checks address the pod by IP
		assertTrue(HostValidationUtil.isAllowedHost("10.1.2.3:4567", ALLOWED, true));
		assertTrue(HostValidationUtil.isAllowedHost("[fd00::1]:4567", ALLOWED, true));

		assertFalse(HostValidationUtil.isAllowedHost("evil.example", ALLOWED, true));
		assertFalse(HostValidationUtil.isAllowedHost("stg.bencloud-stage.aws.epa.gov.evil.example", ALLOWED, true));
		assertFalse(HostValidationUtil.isAllowedHost("evil-stg.bencloud-stage.aws.epa.gov", ALLOWED, true));
		assertFalse(HostValidationUtil.isAllowedHost("999.1.2.3", ALLOWED, true));
		assertFalse(HostValidationUtil.isAllowedHost("", ALLOWED, true));
		assertFalse(HostValidationUtil.isAllowedHost(null, ALLOWED, true));
		assertFalse(HostValidationUtil.isAllowedHost("10.1.2.3", ALLOWED, false));
	}

	@Test
	void forwardedHostIsOptionalButEveryValueMustBeListed() {
		assertTrue(HostValidationUtil.isAllowedForwardedHost(null, ALLOWED));
		assertTrue(HostValidationUtil.isAllowedForwardedHost("stg.bencloud-stage.aws.epa.gov", ALLOWED));
		assertTrue(HostValidationUtil.isAllowedForwardedHost("stg.bencloud-stage.aws.epa.gov, localhost", ALLOWED));

		assertFalse(HostValidationUtil.isAllowedForwardedHost("evil.example", ALLOWED));
		assertFalse(HostValidationUtil.isAllowedForwardedHost("stg.bencloud-stage.aws.epa.gov, evil.example", ALLOWED));
		assertFalse(HostValidationUtil.isAllowedForwardedHost("10.1.2.3", ALLOWED));
		assertFalse(HostValidationUtil.isAllowedForwardedHost("", ALLOWED));
		assertFalse(HostValidationUtil.isAllowedForwardedHost(",", ALLOWED));
	}
}
