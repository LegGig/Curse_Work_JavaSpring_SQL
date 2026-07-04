package ru.polytex.sqlassistant.dto;

import java.util.List;

/**
 * Хранит результат выполнения SQL-запроса
 */
public record QueryResultData(
	List<String> columns,
	List<List<Object>> rows,
	int rowCount
) {
}
