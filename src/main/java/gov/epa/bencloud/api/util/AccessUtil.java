package gov.epa.bencloud.api.util;

import java.util.Optional;

import org.jooq.Condition;
import org.jooq.Table;
import org.jooq.TableField;
import org.jooq.impl.DSL;
import org.pac4j.core.profile.UserProfile;

import gov.epa.bencloud.Constants;
import gov.epa.bencloud.api.CoreApi;
import gov.epa.bencloud.server.database.JooqUtil;

/**
 * Checks whether the caller may see a single row looked up by id. A row is visible
 * when it is shared with everyone, owned by the caller, or the caller is an admin;
 * the same rule the list endpoints apply.
 */
public final class AccessUtil {

	private AccessUtil() {
	}

	/**
	 * @return true if a row with this id exists and the caller may see it
	 */
	public static <R extends org.jooq.Record> boolean canView(Table<R> table, TableField<R, Integer> idField,
			TableField<R, String> userField, TableField<R, Short> sharingField, Integer id,
			Optional<UserProfile> userProfile) {
		if (id == null || userProfile == null || userProfile.isEmpty()) {
			return false;
		}
		Condition condition = idField.eq(id);
		if (!CoreApi.isAdmin(userProfile)) {
			condition = condition.and(visibleTo(userField, sharingField, userProfile.get().getId()));
		}
		return DSL.using(JooqUtil.getJooqConfiguration()).fetchExists(table, condition);
	}

	/**
	 * @return a condition matching rows shared with everyone or owned by userId
	 */
	public static Condition visibleTo(TableField<?, String> userField, TableField<?, Short> sharingField,
			String userId) {
		Condition owned = userId == null ? DSL.falseCondition() : userField.equalIgnoreCase(userId);
		return sharingField == null ? owned : owned.or(sharingField.eq(Constants.SHARING_ALL));
	}
}
