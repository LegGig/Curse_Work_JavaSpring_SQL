package ru.polytex.sqlassistant.exception;

/**
 * Обозначает недоступность внешнего сервиса или инфраструктуры
 */
public class ServiceUnavailableException extends RuntimeException {

	/**
	 * Создает исключение с текстовым описанием причины
	 */
	public ServiceUnavailableException(String message) {
		super(message);
	}

	/**
	 * Создает исключение с причиной и исходным исключением
	 */
	public ServiceUnavailableException(String message, Throwable cause) {
		super(message, cause);
	}
}
