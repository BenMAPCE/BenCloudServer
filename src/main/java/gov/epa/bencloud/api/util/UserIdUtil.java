package gov.epa.bencloud.api.util;

import java.util.Map;
import java.util.Optional;

import org.jooq.Field;
import org.jooq.Record;
import org.jooq.Result;
import org.pac4j.core.profile.UserProfile;

import gov.epa.bencloud.api.CoreApi;

/**
 * Controls when an owner's user id may appear in an API response.
 *
 * Rule: a record's owner user id is returned only to the owner and to admins. Anyone
 * else (for example, a user viewing a record another user has shared) gets null.
 * Every API response field that carries an owner's user id (user_id, task_user_id,
 * batch_task_user_id) should go through this class.
 */
public final class UserIdUtil {

	public static final String USER_ID_KEY = "user_id";

	private UserIdUtil() {
	}

	/**
	 * Identifies the caller once per request, so per-row checks don't repeat the
	 * profile lookups.
	 */
	public static final class Viewer {
		final String userId;
		final boolean admin;

		Viewer(String userId, boolean admin) {
			this.userId = userId;
			this.admin = admin;
		}

		public static Viewer of(Optional<UserProfile> userProfile) {
			if (userProfile == null || userProfile.isEmpty()) {
				return new Viewer(null, false);
			}
			return new Viewer(userProfile.get().getId(), CoreApi.isAdmin(userProfile));
		}

		/**
		 * @return ownerId if this viewer is the owner or an admin, otherwise null
		 */
		public String visibleUserId(String ownerId) {
			if (ownerId == null || admin) {
				return ownerId;
			}
			return userId != null && userId.equalsIgnoreCase(ownerId) ? ownerId : null;
		}
	}

	/**
	 * Nulls userIdField in every record the viewer may not see the owner of.
	 */
	public static void mask(Result<? extends Record> records, Field<String> userIdField, Viewer viewer) {
		for (Record record : records) {
			String ownerId = record.get(userIdField);
			if (ownerId != null && viewer.visibleUserId(ownerId) == null) {
				record.set(userIdField, null);
			}
		}
	}

	/**
	 * Nulls the "user_id" entry of a record map (e.g. HIFConfig.hifRecord) if the viewer
	 * may not see it.
	 */
	public static void mask(Map<String, Object> recordMap, Viewer viewer) {
		if (recordMap == null) {
			return;
		}
		Object ownerId = recordMap.get(USER_ID_KEY);
		if (ownerId != null && viewer.visibleUserId(ownerId.toString()) == null) {
			recordMap.put(USER_ID_KEY, null);
		}
	}
}
