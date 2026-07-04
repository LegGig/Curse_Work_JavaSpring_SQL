package ru.polytex.sqlassistant.service;

import java.util.Locale;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;
import ru.polytex.sqlassistant.exception.UnsafeSqlException;

/**
 * Проверяет SQL на соответствие read-only ограничениям
 */
@Component
public class SqlSafetyValidator {

	private static final Pattern COMMENT_TOKENS = Pattern.compile("(--|/\\*|\\*/)");
	private static final Pattern BLOCKED_KEYWORDS = Pattern.compile(
		"\\b(insert|update|delete|drop|alter|create|truncate|grant|revoke|comment|copy|call|do|merge|vacuum|analyze|reindex|cluster|refresh|commit|rollback|savepoint)\\b",
		Pattern.CASE_INSENSITIVE
	);
	private static final Pattern BLOCKED_FUNCTIONS = Pattern.compile(
		"\\b(pg_sleep|pg_read_file|pg_read_binary_file|pg_write_file|pg_ls_dir|dblink_connect|dblink_exec|lo_import)\\s*\\(",
		Pattern.CASE_INSENSITIVE
	);

	/**
	 * Разрешает только одиночный запрос SELECT или WITH без опасных ключевых слов
	 */
	public void validateReadOnly(String sql) {
		if (sql == null || sql.isBlank()) {
			throw new IllegalArgumentException("SQL must not be blank.");
		}

		String normalized = sql.strip();
		String lowerCaseSql = normalized.toLowerCase(Locale.ROOT);

		if (normalized.contains(";")) {
			throw new UnsafeSqlException("Only a single read-only statement is allowed.");
		}

		// Запрещает комментарии, чтобы не оставлять простой путь обхода keyword-проверок
		if (COMMENT_TOKENS.matcher(normalized).find()) {
			throw new UnsafeSqlException("SQL comments are not allowed.");
		}

		if (!(lowerCaseSql.startsWith("select") || lowerCaseSql.startsWith("with"))) {
			throw new UnsafeSqlException("Only SELECT and WITH statements are allowed.");
		}

		var matcher = BLOCKED_KEYWORDS.matcher(lowerCaseSql);
		if (matcher.find()) {
			throw new UnsafeSqlException("Blocked SQL keyword detected: " + matcher.group(1));
		}

		var functionMatcher = BLOCKED_FUNCTIONS.matcher(lowerCaseSql);
		if (functionMatcher.find()) {
			throw new UnsafeSqlException("Blocked SQL function detected: " + functionMatcher.group(1));
		}
	}
}
