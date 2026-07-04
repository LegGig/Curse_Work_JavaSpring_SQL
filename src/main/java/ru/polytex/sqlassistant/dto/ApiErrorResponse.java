package ru.polytex.sqlassistant.dto;

import java.time.Instant;

/**
 * Описывает унифицированный формат ошибки API
 */
public record ApiErrorResponse(
	Instant timestamp,
	int status,
	String error,
	String message,
	String path
) {
}
