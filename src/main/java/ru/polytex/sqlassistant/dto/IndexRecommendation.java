package ru.polytex.sqlassistant.dto;

import java.util.List;

/**
 * Описывает рекомендацию по индексу
 */
public record IndexRecommendation(
	String tableName,
	List<String> columns,
	String reason
) {
}
