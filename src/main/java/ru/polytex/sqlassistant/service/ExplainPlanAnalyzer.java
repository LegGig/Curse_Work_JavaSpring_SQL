package ru.polytex.sqlassistant.service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;
import ru.polytex.sqlassistant.dto.IndexRecommendation;
import ru.polytex.sqlassistant.dto.PlanFinding;

/**
 * Выполняет deterministic-анализ SQL и EXPLAIN JSON без участия LLM
 */
@Component
public class ExplainPlanAnalyzer {

	private static final double EXPENSIVE_PLAN_COST_THRESHOLD = 1_000D;
	private static final long LARGE_PLAN_ROWS_THRESHOLD = 1_000L;
	private static final Pattern COLUMN_NAME_PATTERN = Pattern.compile("(?<![A-Za-z0-9_])([A-Za-z_][A-Za-z0-9_]*)\\s*(?:=|<|>|<=|>=|<>|!=|\\)|::|\\]|,)");
	private static final Set<String> IGNORED_TOKENS = Set.of(
		"and", "or", "not", "null", "true", "false", "like", "ilike", "similar",
		"in", "is", "on", "as", "case", "when", "then", "else", "end", "any",
		"all", "exists", "join", "inner", "left", "right", "full", "hash", "merge"
	);

	/**
	 * Анализирует SQL и EXPLAIN-план и возвращает структурированные findings
	 */
	public QueryPlanAnalysis analyze(String sql, Map<String, Object> planJson, boolean includeIndexAdvice) {
		List<PlanFinding> findings = new ArrayList<>();
		List<PlanNodeObservation> observations = new ArrayList<>();
		String normalizedSql = sql.strip();
		String lowerCaseSql = normalizedSql.toLowerCase(Locale.ROOT);

		collectSqlFindings(lowerCaseSql, findings);
		collectPlanFindings(planJson.get("Plan"), true, findings, observations);
		findings = aggregateFindings(findings);

		List<String> warnings = findings.stream()
			.filter(finding -> "warning".equalsIgnoreCase(finding.severity()))
			.map(PlanFinding::details)
			.distinct()
			.toList();

		List<IndexRecommendation> recommendations = includeIndexAdvice
			? buildIndexRecommendations(observations)
			: List.of();

		String summary = buildSummary(planJson, findings, warnings, recommendations);
		return new QueryPlanAnalysis(findings, warnings, recommendations, summary);
	}

	/**
	 * Схлопывает шумные повторяющиеся findings в один агрегированный finding
	 */
	private List<PlanFinding> aggregateFindings(List<PlanFinding> findings) {
		List<PlanFinding> aggregatedFindings = new ArrayList<>();
		List<PlanFinding> largePlanRowsFindings = new ArrayList<>();

		for (PlanFinding finding : findings) {
			if ("LARGE_PLAN_ROWS".equals(finding.code())) {
				largePlanRowsFindings.add(finding);
				continue;
			}
			aggregatedFindings.add(finding);
		}

		if (!largePlanRowsFindings.isEmpty()) {
			aggregatedFindings.add(aggregateLargePlanRowsFinding(largePlanRowsFindings));
		}

		return aggregatedFindings;
	}

	/**
	 * Добавляет SQL-эвристики, которые полезны даже без анализа дерева плана
	 */
	private void collectSqlFindings(String lowerCaseSql, List<PlanFinding> findings) {
		if (lowerCaseSql.contains("select *")) {
			findings.add(new PlanFinding(
				"SELECT_STAR",
				"warning",
				"Wide column projection",
				"Avoid SELECT * in production queries. Explicit columns are safer and easier to tune.",
				null,
				null
			));
		}

		if (lowerCaseSql.contains("order by") && !lowerCaseSql.contains("limit")) {
			findings.add(new PlanFinding(
				"ORDER_BY_WITHOUT_LIMIT",
				"warning",
				"Unbounded sort",
				"ORDER BY without LIMIT can become expensive on large datasets.",
				null,
				null
			));
		}
	}

	/**
	 * Рекурсивно обходит узлы EXPLAIN-плана и собирает структурированные наблюдения
	 */
	@SuppressWarnings("unchecked")
	private void collectPlanFindings(
		Object planNode,
		boolean isRootNode,
		List<PlanFinding> findings,
		List<PlanNodeObservation> observations
	) {
		if (!(planNode instanceof Map<?, ?> genericMap)) {
			return;
		}

		Map<String, Object> node = (Map<String, Object>) genericMap;
		String nodeType = toStringOrDefault(node.get("Node Type"), "");
		String relationName = blankToNull(toStringOrDefault(node.get("Relation Name"), ""));
		double totalCost = toDouble(node.get("Total Cost"));
		long planRows = toLong(node.get("Plan Rows"));
		String filter = blankToNull(toStringOrDefault(node.get("Filter"), ""));
		String indexCond = blankToNull(toStringOrDefault(node.get("Index Cond"), ""));
		String hashCond = blankToNull(toStringOrDefault(node.get("Hash Cond"), ""));
		String joinFilter = blankToNull(toStringOrDefault(node.get("Join Filter"), ""));

		observations.add(new PlanNodeObservation(
			nodeType,
			relationName,
			filter,
			indexCond,
			hashCond,
			joinFilter,
			totalCost,
			planRows
		));

		if (nodeType.toLowerCase().contains("seq scan")) {
			String details = filter == null
				? "Sequential scan detected in execution plan. Review WHERE and JOIN columns and existing indexes."
				: "Sequential scan detected in execution plan while filtering rows. Review columns used in the filter and existing indexes.";
			findings.add(new PlanFinding(
				"SEQ_SCAN",
				"warning",
				"Sequential scan detected",
				details,
				relationName,
				filter
			));
		}

		if (nodeType.toLowerCase().contains("sort")) {
			findings.add(new PlanFinding(
				"SORT_NODE",
				"warning",
				"Sort node detected",
				"Query plan contains an explicit Sort node. Sorting can become expensive on large result sets.",
				relationName,
				null
			));
		}

		if (filter != null) {
			findings.add(new PlanFinding(
				"FILTER_CONDITION",
				"info",
				"Filter condition detected",
				"Plan node contains a row filter that may benefit from a matching index strategy.",
				relationName,
				filter
			));
		}

		if (indexCond != null) {
			findings.add(new PlanFinding(
				"INDEX_CONDITION",
				"info",
				"Index condition detected",
				"Plan node already uses an index condition for row access.",
				relationName,
				indexCond
			));
		}

		if (hashCond != null) {
			findings.add(new PlanFinding(
				"HASH_CONDITION",
				"info",
				"Hash join condition detected",
				"Plan node contains a hash join condition. Join keys should be checked for data type consistency and indexing strategy.",
				relationName,
				hashCond
			));
		}

		if (joinFilter != null) {
			findings.add(new PlanFinding(
				"JOIN_FILTER",
				"info",
				"Join filter detected",
				"Plan node contains a join filter that may affect join selectivity and row volume.",
				relationName,
				joinFilter
			));
		}

		if (planRows >= LARGE_PLAN_ROWS_THRESHOLD) {
			findings.add(new PlanFinding(
				"LARGE_PLAN_ROWS",
				isRootNode ? "warning" : "info",
				"Large estimated row count",
				"PostgreSQL expects a large number of rows at this plan node.",
				relationName,
				null
			));
		}

		if (isRootNode && totalCost >= EXPENSIVE_PLAN_COST_THRESHOLD) {
			findings.add(new PlanFinding(
				"EXPENSIVE_TOP_NODE",
				"warning",
				"High estimated total cost",
				"Top-level EXPLAIN node has a high estimated total cost and may need optimization.",
				relationName,
				null
			));
		}

		Object plansObject = node.get("Plans");
		if (plansObject instanceof List<?> children) {
			for (Object child : children) {
				collectPlanFindings(child, false, findings, observations);
			}
		}
	}

	/**
	 * Строит рекомендации по индексам на основе последовательных сканов и условий узлов плана
	 */
	private List<IndexRecommendation> buildIndexRecommendations(List<PlanNodeObservation> observations) {
		Map<String, LinkedHashSet<String>> columnsByTable = new LinkedHashMap<>();
		Map<String, String> reasonsByTable = new LinkedHashMap<>();

		for (PlanNodeObservation observation : observations) {
			if (!observation.nodeType().toLowerCase().contains("seq scan") || observation.relationName() == null) {
				continue;
			}

			LinkedHashSet<String> candidateColumns = columnsByTable.computeIfAbsent(
				observation.relationName(),
				ignored -> new LinkedHashSet<>()
			);

			candidateColumns.addAll(extractCandidateColumns(observation.filter()));
			candidateColumns.addAll(extractCandidateColumns(observation.hashCond()));
			candidateColumns.addAll(extractCandidateColumns(observation.joinFilter()));

			reasonsByTable.put(
				observation.relationName(),
				buildRecommendationReason(observation, candidateColumns)
			);
		}

		List<IndexRecommendation> recommendations = new ArrayList<>();
		for (Map.Entry<String, LinkedHashSet<String>> entry : columnsByTable.entrySet()) {
			String tableName = entry.getKey();
			List<String> columns = List.copyOf(entry.getValue());
			recommendations.add(new IndexRecommendation(
				tableName,
				columns,
				reasonsByTable.getOrDefault(tableName, "Sequential scan detected in execution plan. Review filter and join columns for this table.")
			));
		}
		return recommendations;
	}

	/**
	 * Формирует краткое deterministic-резюме по верхнему узлу плана и найденным наблюдениям
	 */
	private String buildSummary(
		Map<String, Object> planJson,
		List<PlanFinding> findings,
		List<String> warnings,
		List<IndexRecommendation> recommendations
	) {
		Object planObject = planJson.get("Plan");
		if (!(planObject instanceof Map<?, ?> rootPlan)) {
			return "EXPLAIN plan received, but root plan node is missing.";
		}

		String nodeType = toStringOrDefault(rootPlan.get("Node Type"), "unknown");
		String totalCost = toStringOrDefault(rootPlan.get("Total Cost"), "unknown");
		String planRows = toStringOrDefault(rootPlan.get("Plan Rows"), "unknown");
		String topSignals = findings.stream()
			.filter(finding -> "warning".equalsIgnoreCase(finding.severity()))
			.limit(3)
			.map(PlanFinding::title)
			.distinct()
			.reduce((left, right) -> left + "; " + right)
			.orElse("No major warning signals");

		return "Top node: %s, estimated rows: %s, total cost: %s, key signals: %s, warnings: %d, index recommendations: %d."
			.formatted(nodeType, planRows, totalCost, topSignals, warnings.size(), recommendations.size());
	}

	/**
	 * Извлекает предполагаемые колонки из условий плана для рекомендаций по индексам
	 */
	private List<String> extractCandidateColumns(String expression) {
		if (expression == null || expression.isBlank()) {
			return List.of();
		}

		LinkedHashSet<String> columns = new LinkedHashSet<>();
		Matcher matcher = COLUMN_NAME_PATTERN.matcher(expression);
		while (matcher.find()) {
			String token = matcher.group(1);
			String normalized = token.toLowerCase(Locale.ROOT);
			if (!IGNORED_TOKENS.contains(normalized)) {
				columns.add(token);
			}
		}
		return List.copyOf(columns);
	}

	/**
	 * Формирует текст объяснения для рекомендации по индексу
	 */
	private String buildRecommendationReason(PlanNodeObservation observation, Set<String> columns) {
		List<String> reasons = new ArrayList<>();
		if (observation.filter() != null) {
			reasons.add("filter condition");
		}
		if (observation.hashCond() != null || observation.joinFilter() != null) {
			reasons.add("join condition");
		}

		String reasonPrefix = reasons.isEmpty()
			? "Sequential scan detected in execution plan."
			: "Sequential scan detected in execution plan while processing " + String.join(" and ", reasons) + ".";

		if (columns.isEmpty()) {
			return reasonPrefix + " Review filter and join columns and consider an index strategy for this table.";
		}

		return reasonPrefix + " Candidate columns for review: " + String.join(", ", columns) + ".";
	}

	/**
	 * Объединяет сигналы о большом числе строк в один finding с перечислением relation-ов
	 */
	private PlanFinding aggregateLargePlanRowsFinding(List<PlanFinding> findings) {
		LinkedHashSet<String> relations = new LinkedHashSet<>();
		boolean hasWarningSeverity = false;

		for (PlanFinding finding : findings) {
			if ("warning".equalsIgnoreCase(finding.severity())) {
				hasWarningSeverity = true;
			}
			if (finding.relationName() != null && !finding.relationName().isBlank()) {
				relations.add(finding.relationName());
			}
		}

		String details = relations.isEmpty()
			? "PostgreSQL expects a large number of rows in one or more plan nodes."
			: "PostgreSQL expects a large number of rows in one or more plan nodes. Relations involved: " + String.join(", ", relations) + ".";

		String relationName = relations.size() == 1 ? relations.iterator().next() : null;
		return new PlanFinding(
			"LARGE_PLAN_ROWS",
			hasWarningSeverity ? "warning" : "info",
			"Large estimated row count",
			details,
			relationName,
			null
		);
	}

	/**
	 * Преобразует значение в строку с запасным значением по умолчанию
	 */
	private String toStringOrDefault(Object value, String defaultValue) {
		return value == null ? defaultValue : String.valueOf(value);
	}

	/**
	 * Преобразует значение в double для анализа стоимости плана
	 */
	private double toDouble(Object value) {
		if (value instanceof Number number) {
			return number.doubleValue();
		}
		try {
			return value == null ? 0D : Double.parseDouble(String.valueOf(value));
		} catch (NumberFormatException exception) {
			return 0D;
		}
	}

	/**
	 * Преобразует значение в long для анализа оценки числа строк
	 */
	private long toLong(Object value) {
		if (value instanceof Number number) {
			return number.longValue();
		}
		try {
			return value == null ? 0L : Long.parseLong(String.valueOf(value));
		} catch (NumberFormatException exception) {
			return 0L;
		}
	}

	/**
	 * Преобразует пустую строку в null для полей, которые не всегда есть в плане
	 */
	private String blankToNull(String value) {
		return value == null || value.isBlank() ? null : value;
	}

	/**
	 * Описывает технические детали отдельного узла плана для дальнейшего анализа
	 */
	private record PlanNodeObservation(
		String nodeType,
		String relationName,
		String filter,
		String indexCond,
		String hashCond,
		String joinFilter,
		double totalCost,
		long planRows
	) {
	}
}
