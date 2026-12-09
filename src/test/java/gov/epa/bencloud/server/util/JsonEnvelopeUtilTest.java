package gov.epa.bencloud.server.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.io.IOException;
import java.io.StringWriter;

import org.junit.jupiter.api.Test;

class JsonEnvelopeUtilTest {

	@Test
	void wrapsTopLevelArrays() {
		assertEquals("{\"data\":[]}", JsonEnvelopeUtil.wrapIfArray("[]"));
		assertEquals("{\"data\":[{\"id\":1}]}", JsonEnvelopeUtil.wrapIfArray("[{\"id\":1}]"));
		assertEquals("{\"data\":\n  [1, 2]}", JsonEnvelopeUtil.wrapIfArray("\n  [1, 2]"));
		assertEquals("{\"data\":﻿[1]}", JsonEnvelopeUtil.wrapIfArray("﻿[1]"));
	}

	@Test
	void leavesEverythingElseAlone() {
		assertNull(JsonEnvelopeUtil.wrapIfArray(null));
		assertNull(JsonEnvelopeUtil.wrapIfArray(""));
		assertNull(JsonEnvelopeUtil.wrapIfArray("   "));
		assertNull(JsonEnvelopeUtil.wrapIfArray("{\"records\":[1]}"));
		assertNull(JsonEnvelopeUtil.wrapIfArray("\"[not an array]\""));
		assertNull(JsonEnvelopeUtil.wrapIfArray("column,row\n1,2"));
	}

	@Test
	void streamedEnvelopeMatchesFilterOutput() throws IOException {
		StringWriter writer = new StringWriter();
		writer.write(JsonEnvelopeUtil.PREFIX);
		writer.write("[{\"id\":1}]");
		JsonEnvelopeUtil.endStreamedArray(writer);
		assertEquals(JsonEnvelopeUtil.wrapIfArray("[{\"id\":1}]"), writer.toString());
	}
}
