package gov.epa.bencloud.api.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Record2;
import org.jooq.Result;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.jooq.impl.SQLDataType;
import org.junit.jupiter.api.Test;
import org.pac4j.core.profile.CommonProfile;
import org.pac4j.core.profile.UserProfile;

import gov.epa.bencloud.Constants;
import gov.epa.bencloud.api.util.UserIdUtil.Viewer;

class UserIdUtilTest {

	private static final Viewer ALICE = new Viewer("alice", false);
	private static final Viewer ADMIN = new Viewer("admin", true);
	private static final Viewer ANONYMOUS = new Viewer(null, false);

	@Test
	void ownerSeesOwnUserIdCaseInsensitively() {
		assertEquals("alice", ALICE.visibleUserId("alice"));
		assertEquals("ALICE", ALICE.visibleUserId("ALICE"));
	}

	@Test
	void otherUsersIdsAreHidden() {
		assertNull(ALICE.visibleUserId("bob"));
		assertNull(ANONYMOUS.visibleUserId("bob"));
	}

	@Test
	void adminSeesEveryUserId() {
		assertEquals("bob", ADMIN.visibleUserId("bob"));
		assertEquals("alice", ADMIN.visibleUserId("alice"));
	}

	@Test
	void nullOwnerStaysNull() {
		assertNull(ALICE.visibleUserId(null));
		assertNull(ADMIN.visibleUserId(null));
	}

	@Test
	void viewerFromProfile() {
		CommonProfile user = new CommonProfile();
		user.setId("alice");
		CommonProfile admin = new CommonProfile();
		admin.setId("root");
		admin.addRole(Constants.ROLE_ADMIN);

		assertEquals("alice", Viewer.of(Optional.<UserProfile>of(user)).visibleUserId("alice"));
		assertNull(Viewer.of(Optional.<UserProfile>of(user)).visibleUserId("bob"));
		assertEquals("bob", Viewer.of(Optional.<UserProfile>of(admin)).visibleUserId("bob"));
		assertNull(Viewer.of(Optional.empty()).visibleUserId("bob"));
		assertNull(Viewer.of(null).visibleUserId("bob"));
	}

	@Test
	void masksResultRowsOwnedByOthers() {
		DSLContext ctx = DSL.using(SQLDialect.POSTGRES);
		Field<Integer> id = DSL.field("id", SQLDataType.INTEGER);
		Field<String> userId = DSL.field("user_id", SQLDataType.CLOB);
		Result<Record2<Integer, String>> rows = ctx.newResult(id, userId);
		rows.add(row(ctx, id, userId, 1, "alice"));
		rows.add(row(ctx, id, userId, 2, "bob"));
		rows.add(row(ctx, id, userId, 3, null));

		UserIdUtil.mask(rows, userId, ALICE);

		assertEquals("alice", rows.get(0).get(userId));
		assertNull(rows.get(1).get(userId));
		assertNull(rows.get(2).get(userId));
		assertEquals(Integer.valueOf(2), rows.get(1).get(id));
	}

	@Test
	void masksRecordMapOwnedByOthers() {
		Map<String, Object> bobs = new HashMap<>(Map.of("id", 7, "user_id", "bob"));
		UserIdUtil.mask(bobs, ALICE);
		assertNull(bobs.get("user_id"));
		assertEquals(7, bobs.get("id"));

		Map<String, Object> alices = new HashMap<>(Map.of("id", 8, "user_id", "alice"));
		UserIdUtil.mask(alices, ALICE);
		assertEquals("alice", alices.get("user_id"));

		Map<String, Object> bobsForAdmin = new HashMap<>(Map.of("user_id", "bob"));
		UserIdUtil.mask(bobsForAdmin, ADMIN);
		assertEquals("bob", bobsForAdmin.get("user_id"));

		UserIdUtil.mask((Map<String, Object>) null, ALICE);
	}

	private static Record2<Integer, String> row(DSLContext ctx, Field<Integer> id, Field<String> userId,
			Integer idValue, String userIdValue) {
		Record2<Integer, String> r = ctx.newRecord(id, userId);
		r.set(id, idValue);
		r.set(userId, userIdValue);
		return r;
	}
}
