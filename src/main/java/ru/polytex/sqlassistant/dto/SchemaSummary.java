package ru.polytex.sqlassistant.dto;

import java.util.List;

/**
 * Хранит краткую информацию об извлеченной схеме базы данных
 */
public record SchemaSummary(
	boolean schemaExtracted,
	List<String> tables,
	List<String> keyColumns,
	List<String> indexes,
	String source
) {
}
