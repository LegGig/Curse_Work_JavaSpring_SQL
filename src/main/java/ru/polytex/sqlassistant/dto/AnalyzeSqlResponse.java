package ru.polytex.sqlassistant.dto;

import java.util.List;
import java.util.Map;

/**
 * Описывает ответ на запрос анализа SQL
 */
public record AnalyzeSqlResponse(
	SchemaSummary schemaSummary,
	String generatedSql,
	QueryResultData queryResult,
	String resultExplanation,
	Map<String, Object> planJson,
	List<String> warnings
) {
}
