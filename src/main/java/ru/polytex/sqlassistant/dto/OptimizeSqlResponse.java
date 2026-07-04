package ru.polytex.sqlassistant.dto;

import java.util.List;
import java.util.Map;

/**
 * Описывает ответ на запрос оптимизации SQL
 */
public record OptimizeSqlResponse(
	String originalSql,
	String optimizedSql,
	Map<String, Object> planJson,
	List<PlanFinding> findings,
	String analysisSummary,
	String optimizationSummary,
	boolean llmAssisted,
	List<IndexRecommendation> indexRecommendations,
	String optimizationVerdict,
	List<String> warnings,
	SchemaSummary schemaSummary
) {
}
