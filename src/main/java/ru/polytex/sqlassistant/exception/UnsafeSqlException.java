package ru.polytex.sqlassistant.exception;

/**
 * Обозначает нарушение ограничений безопасности SQL
 */
public class UnsafeSqlException extends RuntimeException {

	/**
	 * Создает исключение с текстовым описанием причины
	 */
	public UnsafeSqlException(String message) {
		super(message);
	}
}
