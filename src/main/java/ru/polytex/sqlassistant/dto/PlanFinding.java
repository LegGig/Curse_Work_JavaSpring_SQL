package ru.polytex.sqlassistant.dto;

/**
 * Описывает структурированное наблюдение по EXPLAIN-плану или SQL-эвристике
 *
 * @param code Машиночитаемый код найденной проблемы или рекомендации
 * @param severity Уровень важности наблюдения для отображения в интерфейсе
 * @param title Краткий человекочитаемый заголовок наблюдения
 * @param details Подробное описание причины и возможного влияния наблюдения
 * @param relationName Имя таблицы или отношения, к которому относится наблюдение
 * @param expression SQL-выражение или условие, связанное с наблюдением
 */
public record PlanFinding(
	String code,
	String severity,
	String title,
	String details,
	String relationName,
	String expression
) {
}
