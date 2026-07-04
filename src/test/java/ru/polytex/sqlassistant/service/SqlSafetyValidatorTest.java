package ru.polytex.sqlassistant.service;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;
import ru.polytex.sqlassistant.exception.UnsafeSqlException;

/**
 * Проверяет учебные ограничения read-only безопасности для SQL
 */
class SqlSafetyValidatorTest {

	private final SqlSafetyValidator validator = new SqlSafetyValidator();

	/**
	 * Разрешает простой SELECT-запрос без запрещенных конструкций
	 */
	@Test
	void allowsPlainSelectStatement() {
		assertDoesNotThrow(() -> validator.validateReadOnly("SELECT id, name FROM employees"));
	}

	/**
	 * Разрешает CTE-запрос, если он остается read-only
	 */
	@Test
	void allowsReadOnlyWithStatement() {
		assertDoesNotThrow(() -> validator.validateReadOnly("""
			WITH recent_employees AS (
			    SELECT id, created_at
			    FROM employees
			)
			SELECT *
			FROM recent_employees
			"""));
	}

	/**
	 * Отклоняет пустой SQL
	 */
	@Test
	void rejectsBlankSql() {
		assertThrows(IllegalArgumentException.class, () -> validator.validateReadOnly("   "));
	}

	/**
	 * Отклоняет многооператорный SQL
	 */
	@Test
	void rejectsStatementSeparator() {
		assertThrows(UnsafeSqlException.class, () -> validator.validateReadOnly("SELECT 1; DROP TABLE employees"));
	}

	/**
	 * Отклоняет SQL-комментарии
	 */
	@Test
	void rejectsLineComment() {
		assertThrows(UnsafeSqlException.class, () -> validator.validateReadOnly("SELECT 1 -- hidden tail"));
	}

	/**
	 * Отклоняет блочные SQL-комментарии
	 */
	@Test
	void rejectsBlockComment() {
		assertThrows(UnsafeSqlException.class, () -> validator.validateReadOnly("SELECT /* hidden */ 1"));
	}

	/**
	 * Отклоняет изменение данных внутри CTE
	 */
	@Test
	void rejectsWriteOperationInsideWithStatement() {
		assertThrows(UnsafeSqlException.class, () -> validator.validateReadOnly("""
			WITH deleted_rows AS (
			    DELETE FROM employees
			    RETURNING id
			)
			SELECT *
			FROM deleted_rows
			"""));
	}

	/**
	 * Отклоняет очевидно нежелательные функции PostgreSQL
	 */
	@Test
	void rejectsBlockedPostgresFunction() {
		assertThrows(UnsafeSqlException.class, () -> validator.validateReadOnly("SELECT pg_sleep(5)"));
	}

	/**
	 * Отклоняет SQL, который не начинается с SELECT или WITH
	 */
	@Test
	void rejectsNonSelectStatement() {
		assertThrows(UnsafeSqlException.class, () -> validator.validateReadOnly("UPDATE employees SET name = 'Alice'"));
	}

	/**
	 * Отклоняет заблокированные ключевые слова даже внутри SELECT-выражения
	 */
	@Test
	void rejectsBlockedKeywordInsideSelect() {
		assertThrows(UnsafeSqlException.class, () -> validator.validateReadOnly("SELECT copy FROM employees"));
	}

	/**
	 * Отклоняет опасные файловые функции PostgreSQL
	 */
	@Test
	void rejectsBlockedFileFunction() {
		assertThrows(UnsafeSqlException.class, () -> validator.validateReadOnly("SELECT pg_read_file('postgresql.conf')"));
	}
}
