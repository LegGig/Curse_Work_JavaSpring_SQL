package ru.polytex.sqlassistant.exception;

/**
 * Обозначает ситуацию, когда запрос корректен по форме, но не может быть обработан
 */
public class UnprocessableEntityException extends RuntimeException {

	/**
	 * Создает исключение с текстовым описанием причины
	 */
	public UnprocessableEntityException(String message) {
		super(message);
	}
}
