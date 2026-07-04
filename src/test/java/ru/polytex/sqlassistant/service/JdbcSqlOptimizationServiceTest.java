package ru.polytex.sqlassistant.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import ru.polytex.sqlassistant.dto.ConnectionDetails;
import ru.polytex.sqlassistant.dto.IndexRecommendation;
import ru.polytex.sqlassistant.dto.OptimizeSqlRequest;
import ru.polytex.sqlassistant.dto.OptimizeSqlResponse;
import ru.polytex.sqlassistant.dto.PlanFinding;
import ru.polytex.sqlassistant.dto.SchemaSummary;
import ru.polytex.sqlassistant.exception.ServiceUnavailableException;

@ExtendWith(MockitoExtension.class)
class JdbcSqlOptimizationServiceTest {

	private static final ConnectionDetails CONNECTION = new ConnectionDetails(
		"localhost",
		5432,
		"postgres",
		"postgres",
		"postgres"
	);

	private static final String SQL = "SELECT * FROM employees ORDER BY created_at";

	@Mock
	private SqlSafetyValidator sqlSafetyValidator;

	@Mock
	private PostgresJdbcClient postgresJdbcClient;

	@Mock
	private OllamaChatClient ollamaChatClient;

	@Mock
	private ExplainPlanAnalyzer explainPlanAnalyzer;

	@InjectMocks
	private JdbcSqlOptimizationService service;

	@Test
	void returnsDeterministicOptimizationWhenOllamaDisabled() {
		Map<String, Object> planJson = planJson();
		QueryPlanAnalysis analysis = planAnalysis(
			List.of("ORDER BY without LIMIT can become expensive on large datasets."),
			List.of(indexRecommendation())
		);
		when(postgresJdbcClient.readSchema(CONNECTION)).thenReturn(schemaSnapshot());
		when(postgresJdbcClient.explainQuery(CONNECTION, SQL)).thenReturn(planJson);
		when(explainPlanAnalyzer.analyze(SQL, planJson, true)).thenReturn(analysis);
		when(ollamaChatClient.isEnabled()).thenReturn(false);

		OptimizeSqlResponse response = service.optimize(new OptimizeSqlRequest(
			CONNECTION,
			"  " + SQL + "  ",
			true
		));

		assertEquals(SQL, response.originalSql());
		assertEquals(SQL, response.optimizedSql());
		assertFalse(response.llmAssisted());
		assertEquals(analysis.findings(), response.findings());
		assertEquals(analysis.indexRecommendations(), response.indexRecommendations());
		assertTrue(response.optimizationVerdict().contains("optimization opportunities"));
		verify(sqlSafetyValidator).validateReadOnly(SQL);
		verify(explainPlanAnalyzer).analyze(SQL, planJson, true);
	}

	@Test
	void appliesOllamaAdviceAndValidatesOptimizedSql() {
		Map<String, Object> planJson = planJson();
		QueryPlanAnalysis analysis = planAnalysis(List.of(), List.of(indexRecommendation()));
		OllamaChatClient.OptimizationAdvice advice = new OllamaChatClient.OptimizationAdvice(
			"SELECT id, name FROM employees ORDER BY created_at",
			"Selected explicit columns and kept sorting.",
			"SQL rewrite is minor; review index opportunities."
		);
		when(postgresJdbcClient.readSchema(CONNECTION)).thenReturn(schemaSnapshot());
		when(postgresJdbcClient.explainQuery(CONNECTION, SQL)).thenReturn(planJson);
		when(explainPlanAnalyzer.analyze(SQL, planJson, true)).thenReturn(analysis);
		when(ollamaChatClient.isEnabled()).thenReturn(true);
		when(ollamaChatClient.suggestOptimization(
			eq(SQL),
			eq(planJson),
			eq(analysis.findings()),
			eq(analysis.indexRecommendations()),
			eq(analysis.warnings()),
			eq(schemaSummary()),
			eq(analysis.summary())
		)).thenReturn(advice);

		OptimizeSqlResponse response = service.optimize(new OptimizeSqlRequest(
			CONNECTION,
			SQL,
			true
		));

		assertEquals(advice.optimizedSql(), response.optimizedSql());
		assertEquals(advice.optimizationSummary(), response.optimizationSummary());
		assertEquals(advice.optimizationVerdict(), response.optimizationVerdict());
		assertTrue(response.llmAssisted());
		verify(sqlSafetyValidator).validateReadOnly(SQL);
		verify(sqlSafetyValidator).validateReadOnly(advice.optimizedSql());
	}

	@Test
	void keepsDeterministicResultWhenOptionalOllamaFails() {
		Map<String, Object> planJson = planJson();
		QueryPlanAnalysis analysis = planAnalysis(List.of(), List.of(indexRecommendation()));
		when(postgresJdbcClient.readSchema(CONNECTION)).thenReturn(schemaSnapshot());
		when(postgresJdbcClient.explainQuery(CONNECTION, SQL)).thenReturn(planJson);
		when(explainPlanAnalyzer.analyze(SQL, planJson, true)).thenReturn(analysis);
		when(ollamaChatClient.isEnabled()).thenReturn(true);
		when(ollamaChatClient.isRequired()).thenReturn(false);
		when(ollamaChatClient.suggestOptimization(any(), any(), any(), any(), any(), any(), any()))
			.thenThrow(new ServiceUnavailableException("Ollama is unavailable."));

		OptimizeSqlResponse response = service.optimize(new OptimizeSqlRequest(
			CONNECTION,
			SQL,
			true
		));

		assertEquals(SQL, response.optimizedSql());
		assertFalse(response.llmAssisted());
		assertTrue(response.warnings().stream().anyMatch(warning -> warning.contains("Ollama optimization is unavailable")));
	}

	@Test
	void propagatesRequiredOllamaFailure() {
		Map<String, Object> planJson = planJson();
		QueryPlanAnalysis analysis = planAnalysis(List.of(), List.of());
		when(postgresJdbcClient.readSchema(CONNECTION)).thenReturn(schemaSnapshot());
		when(postgresJdbcClient.explainQuery(CONNECTION, SQL)).thenReturn(planJson);
		when(explainPlanAnalyzer.analyze(SQL, planJson, false)).thenReturn(analysis);
		when(ollamaChatClient.isEnabled()).thenReturn(true);
		when(ollamaChatClient.isRequired()).thenReturn(true);
		when(ollamaChatClient.suggestOptimization(any(), any(), any(), any(), any(), any(), any()))
			.thenThrow(new ServiceUnavailableException("Ollama is required."));

		assertThrows(ServiceUnavailableException.class, () -> service.optimize(new OptimizeSqlRequest(
			CONNECTION,
			SQL,
			false
		)));
	}

	private QueryPlanAnalysis planAnalysis(
		List<String> warnings,
		List<IndexRecommendation> recommendations
	) {
		return new QueryPlanAnalysis(
			List.of(new PlanFinding(
				"SORT_NODE",
				"warning",
				"Sort node detected",
				"Query plan contains an explicit Sort node. Sorting can become expensive on large result sets.",
				null,
				null
			)),
			warnings,
			recommendations,
			"Top node: Sort, estimated rows: 100, total cost: 150.0, key signals: Sort node detected, warnings: 1, index recommendations: 1."
		);
	}

	private IndexRecommendation indexRecommendation() {
		return new IndexRecommendation(
			"employees",
			List.of("created_at"),
			"Sorting can benefit from reviewing an index on employees(created_at)."
		);
	}

	private PostgresJdbcClient.SchemaSnapshot schemaSnapshot() {
		return new PostgresJdbcClient.SchemaSnapshot(
			schemaSummary(),
			List.of(new PostgresJdbcClient.TableRef("public", "employees")),
			Map.of("public.employees", List.of("id")),
			Map.of("public.employees", List.of("id", "name", "created_at"))
		);
	}

	private SchemaSummary schemaSummary() {
		return new SchemaSummary(
			true,
			List.of("public.employees"),
			List.of("public.employees.id"),
			List.of("public.employees:employees_pkey"),
			"postgresql"
		);
	}

	private Map<String, Object> planJson() {
		return Map.of(
			"Plan", Map.of(
				"Node Type", "Sort",
				"Plan Rows", 100,
				"Total Cost", 150.0
			)
		);
	}
}
