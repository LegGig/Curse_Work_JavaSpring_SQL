package ru.polytex.sqlassistant.service;

import java.util.List;
import ru.polytex.sqlassistant.dto.IndexRecommendation;
import ru.polytex.sqlassistant.dto.PlanFinding;

/**
 * Хранит deterministic-результат анализа SQL и EXPLAIN-плана
 */
public record QueryPlanAnalysis(
	List<PlanFinding> findings,
	List<String> warnings,
	List<IndexRecommendation> indexRecommendations,
	String summary
) {
}
