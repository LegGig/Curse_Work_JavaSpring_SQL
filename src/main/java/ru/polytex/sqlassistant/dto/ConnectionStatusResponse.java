package ru.polytex.sqlassistant.dto;

/**
 * Описывает результат проверки подключения к базе данных
 */
public record ConnectionStatusResponse(
	boolean connected,
	String database,
	String message,
	SchemaSummary schemaSummary
) {
}
