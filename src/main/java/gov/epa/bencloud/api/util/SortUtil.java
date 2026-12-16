package gov.epa.bencloud.api.util;

import java.util.Map;
import java.util.regex.Pattern;

import org.jooq.Field;
import org.jooq.impl.DSL;

/**
 * Validates client-supplied sort column names.
 *
 * Sort columns arrive as request parameters ({@code sortBy}). They must only ever reach
 * the query as a quoted identifier ({@link #sortField}), never as SQL text.
 */
public final class SortUtil {

	private static final Pattern IDENTIFIER = Pattern.compile("^[a-z_][a-z0-9_]{0,62}$");

	// UI column names that don't match a result column directly
	private static final Map<String, String> ALIASES = Map.of("user", "user_id");

	private SortUtil() {
	}

	/**
	 * @return the column name to sort by, or "" (meaning "use the default sort") if
	 *         sortBy is null, blank, or not a plain lowercase column identifier
	 */
	public static String safeSortBy(String sortBy) {
		if (sortBy == null) {
			return "";
		}
		String s = sortBy.trim();
		s = ALIASES.getOrDefault(s, s);
		return IDENTIFIER.matcher(s).matches() ? s : "";
	}

	/**
	 * @return a quoted-identifier field for a column name already checked by
	 *         {@link #safeSortBy}
	 */
	public static Field<Object> sortField(String safeSortBy) {
		return DSL.field(DSL.name(safeSortBy));
	}
}
