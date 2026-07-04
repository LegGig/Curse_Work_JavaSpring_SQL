package ru.polytex.sqlassistant.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Проверяет deterministic-анализ SQL и EXPLAIN-плана
 */
class ExplainPlanAnalyzerTest {

	private final ExplainPlanAnalyzer analyzer = new ExplainPlanAnalyzer();

	/**
	 * Выделяет SQL-эвристики и признаки из дерева EXPLAIN-плана
	 */
	@Test
	void collectsFindingsWarningsAndRecommendations() {
		QueryPlanAnalysis analysis = analyzer.analyze(
			"SELECT * FROM employees ORDER BY created_at",
			Map.of(
				"Plan", Map.of(
					"Node Type", "Sort",
					"Plan Rows", 2500,
					"Total Cost", 2048.5,
					"Plans", List.of(
						Map.of(
							"Node Type", "Seq Scan",
							"Relation Name", "employees",
							"Filter", "(department_id = 10)",
							"Plan Rows", 2500,
							"Total Cost", 512.0
						)
					)
				)
			),
			true
		);

		assertTrue(analysis.findings().stream().anyMatch(finding -> "SELECT_STAR".equals(finding.code())));
		assertTrue(analysis.findings().stream().anyMatch(finding -> "ORDER_BY_WITHOUT_LIMIT".equals(finding.code())));
		assertTrue(analysis.findings().stream().anyMatch(finding -> "SORT_NODE".equals(finding.code())));
		assertTrue(analysis.findings().stream().anyMatch(finding -> "SEQ_SCAN".equals(finding.code())));
		assertTrue(analysis.findings().stream().anyMatch(finding -> "FILTER_CONDITION".equals(finding.code())));
		assertTrue(analysis.findings().stream().anyMatch(finding -> "EXPENSIVE_TOP_NODE".equals(finding.code())));
		assertTrue(analysis.findings().stream().anyMatch(finding -> "LARGE_PLAN_ROWS".equals(finding.code())));
		assertEquals(1, analysis.findings().stream().filter(finding -> "LARGE_PLAN_ROWS".equals(finding.code())).count());
		assertTrue(analysis.findings().stream()
			.filter(finding -> "LARGE_PLAN_ROWS".equals(finding.code()))
			.anyMatch(finding -> finding.details().contains("employees")));
		assertEquals(1, analysis.indexRecommendations().size());
		assertEquals("employees", analysis.indexRecommendations().get(0).tableName());
		assertTrue(analysis.indexRecommendations().get(0).columns().contains("department_id"));
		assertTrue(analysis.summary().contains("key signals:"));
	}

	/**
	 * Не строит рекомендации по индексам, если они отключены
	 */
	@Test
	void skipsIndexRecommendationsWhenDisabled() {
		QueryPlanAnalysis analysis = analyzer.analyze(
			"SELECT id FROM employees",
			Map.of(
				"Plan", Map.of(
					"Node Type", "Seq Scan",
					"Relation Name", "employees",
					"Plan Rows", 10,
					"Total Cost", 12.0
				)
			),
			false
		);

		assertTrue(analysis.findings().stream().anyMatch(finding -> "SEQ_SCAN".equals(finding.code())));
		assertTrue(analysis.indexRecommendations().isEmpty());
	}

	/**
	 * Возвращает fallback-резюме, если корневой узел плана отсутствует
	 */
	@Test
	void returnsFallbackSummaryWhenRootPlanIsMissing() {
		QueryPlanAnalysis analysis = analyzer.analyze(
			"SELECT id FROM employees LIMIT 10",
			Map.of("Unexpected", Map.of()),
			true
		);

		assertTrue(analysis.findings().isEmpty());
		assertTrue(analysis.warnings().isEmpty());
		assertTrue(analysis.indexRecommendations().isEmpty());
		assertEquals("EXPLAIN plan received, but root plan node is missing.", analysis.summary());
	}

	/**
	 * Фиксирует условия JOIN и уже используемые index conditions
	 */
	@Test
	void collectsJoinAndIndexConditionFindings() {
		QueryPlanAnalysis analysis = analyzer.analyze(
			"SELECT e.id FROM employees e JOIN departments d ON e.department_id = d.id LIMIT 10",
			Map.of(
				"Plan", Map.of(
					"Node Type", "Hash Join",
					"Plan Rows", 20,
					"Total Cost", 40.0,
					"Hash Cond", "(e.department_id = d.id)",
					"Join Filter", "(e.active = true)",
					"Plans", List.of(
						Map.of(
							"Node Type", "Index Scan",
							"Relation Name", "employees",
							"Index Cond", "(id = 10)",
							"Plan Rows", "5",
							"Total Cost", "10.5"
						)
					)
				)
			),
			true
		);

		assertTrue(analysis.findings().stream().anyMatch(finding -> "HASH_CONDITION".equals(finding.code())));
		assertTrue(analysis.findings().stream().anyMatch(finding -> "JOIN_FILTER".equals(finding.code())));
		assertTrue(analysis.findings().stream().anyMatch(finding -> "INDEX_CONDITION".equals(finding.code())));
		assertTrue(analysis.summary().contains("Hash Join"));
	}
}
