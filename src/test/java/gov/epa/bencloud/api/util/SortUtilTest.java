package gov.epa.bencloud.api.util;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.Test;

class SortUtilTest {

	@Test
	void acceptsPlainColumnNames() {
		assertEquals("endpoint_name", SortUtil.safeSortBy("endpoint_name"));
		assertEquals("p1_beta", SortUtil.safeSortBy("p1_beta"));
		assertEquals("name", SortUtil.safeSortBy(" name "));
	}

	@Test
	void mapsUserColumnToUserId() {
		assertEquals("user_id", SortUtil.safeSortBy("user"));
	}

	@Test
	void rejectsAnythingElse() {
		for (String bad : new String[] { null, "", "   ", "1/0", "pg_sleep(1)", "(select 1)", "name desc",
				"name;drop table x", "Name", "a.b", "\"name\"", "name--", "1name" }) {
			assertEquals("", SortUtil.safeSortBy(bad), String.valueOf(bad));
		}
	}

	@Test
	void sortFieldIsAQuotedIdentifier() {
		String sql = DSL.using(SQLDialect.POSTGRES).render(SortUtil.sortField("endpoint_name").asc());
		assertEquals("\"endpoint_name\" asc", sql);
	}
}
