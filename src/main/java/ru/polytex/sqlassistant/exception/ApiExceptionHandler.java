package ru.polytex.sqlassistant.exception;

import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import ru.polytex.sqlassistant.dto.ApiErrorResponse;

/**
 * Преобразует внутренние исключения приложения в единый формат ответа API
 */
@RestControllerAdvice
public class ApiExceptionHandler {

	/**
	 * Возвращает ошибку валидации входных данных
	 */
	@ExceptionHandler(MethodArgumentNotValidException.class)
	public ResponseEntity<ApiErrorResponse> handleValidation(
		MethodArgumentNotValidException exception,
		HttpServletRequest request
	) {
		String message = exception.getBindingResult()
			.getFieldErrors()
			.stream()
			.map(error -> error.getField() + ": " + error.getDefaultMessage())
			.collect(Collectors.joining("; "));
		return buildResponse(HttpStatus.BAD_REQUEST, message, request);
	}

	/**
	 * Возвращает ошибку некорректного JSON в теле запроса
	 */
	@ExceptionHandler(HttpMessageNotReadableException.class)
	public ResponseEntity<ApiErrorResponse> handleUnreadable(
		HttpMessageNotReadableException exception,
		HttpServletRequest request
	) {
		return buildResponse(HttpStatus.BAD_REQUEST, "Request body contains malformed JSON.", request);
	}

	/**
	 * Возвращает ошибку небезопасного SQL
	 */
	@ExceptionHandler(UnsafeSqlException.class)
	public ResponseEntity<ApiErrorResponse> handleUnsafeSql(
		UnsafeSqlException exception,
		HttpServletRequest request
	) {
		return buildResponse(HttpStatus.FORBIDDEN, exception.getMessage(), request);
	}

	/**
	 * Возвращает ошибку некорректных аргументов
	 */
	@ExceptionHandler(IllegalArgumentException.class)
	public ResponseEntity<ApiErrorResponse> handleIllegalArgument(
		IllegalArgumentException exception,
		HttpServletRequest request
	) {
		return buildResponse(HttpStatus.BAD_REQUEST, exception.getMessage(), request);
	}

	/**
	 * Возвращает ошибку невозможности обработать запрос
	 */
	@ExceptionHandler(UnprocessableEntityException.class)
	public ResponseEntity<ApiErrorResponse> handleUnprocessableEntity(
		UnprocessableEntityException exception,
		HttpServletRequest request
	) {
		return buildResponse(HttpStatus.UNPROCESSABLE_ENTITY, exception.getMessage(), request);
	}

	/**
	 * Возвращает ошибку недоступности внешнего сервиса
	 */
	@ExceptionHandler(ServiceUnavailableException.class)
	public ResponseEntity<ApiErrorResponse> handleServiceUnavailable(
		ServiceUnavailableException exception,
		HttpServletRequest request
	) {
		return buildResponse(HttpStatus.SERVICE_UNAVAILABLE, exception.getMessage(), request);
	}

	/**
	 * Собирает унифицированное тело ответа об ошибке
	 */
	private ResponseEntity<ApiErrorResponse> buildResponse(
		HttpStatus status,
		String message,
		HttpServletRequest request
	) {
		ApiErrorResponse body = new ApiErrorResponse(
			Instant.now(),
			status.value(),
			status.getReasonPhrase(),
			message,
			request.getRequestURI()
		);
		return ResponseEntity.status(status).body(body);
	}
}
