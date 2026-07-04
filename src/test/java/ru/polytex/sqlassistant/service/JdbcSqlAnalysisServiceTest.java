package ru.polytex.sqlassistant.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import ru.polytex.sqlassistant.dto.AnalyzeSqlRequest;
import ru.polytex.sqlassistant.dto.AnalyzeSqlResponse;
import ru.polytex.sqlassistant.dto.ConnectionDetails;
import ru.polytex.sqlassistant.dto.QueryResultData;
import ru.polytex.sqlassistant.dto.SchemaSummary;
import ru.polytex.sqlassistant.exception.ServiceUnavailableException;
import ru.polytex.sqlassistant.exception.UnprocessableEntityException;

@ExtendWith(MockitoExtension.class)
class JdbcSqlAnalysisServiceTest {

	private static final ConnectionDetails CONNECTION = new ConnectionDetails(
		"localhost",
		5432,
		"postgres",
		"postgres",
		"postgres"
	);

	@Mock
	private SqlSafetyValidator sqlSafetyValidator;

	@Mock
	private PostgresJdbcClient postgresJdbcClient;

	@Mock
	private OllamaChatClient ollamaChatClient;

	@InjectMocks
	private JdbcSqlAnalysisService service;

	@Test
	void usesRawSqlQuestionWithoutExecutionPlan() {
		String sql = "SELECT id, name FROM employees";
		QueryResultData queryResult = new QueryResultData(
			List.of("id", "name"),
			List.of(List.of(1, "Alice")),
			1
		);
		when(postgresJdbcClient.readSchema(CONNECTION)).thenReturn(schemaSnapshot());
		when(postgresJdbcClient.executeReadOnlyQuery(CONNECTION, sql, 100)).thenReturn(queryResult);
		when(ollamaChatClient.isEnabled()).thenReturn(false);

		AnalyzeSqlResponse response = service.analyze(new AnalyzeSqlRequest(
			CONNECTION,
			sql,
			false,
			null
		));

		assertEquals(sql, response.generatedSql());
		assertEquals(queryResult, response.queryResult());
		assertNull(response.planJson());
		assertTrue(response.resultExplanation().contains("Returned 1 row"));
		assertTrue(response.warnings().stream().anyMatch(warning -> warning.contains("row_limit=100")));
		verify(sqlSafetyValidator).validateReadOnly(sql);
		verify(postgresJdbcClient).executeReadOnlyQuery(CONNECTION, sql, 100);
	}

	@Test
	void generatesSqlWithOllamaAndExplainsResult() {
		String generatedSql = "SELECT name FROM employees LIMIT 10";
		QueryResultData queryResult = new QueryResultData(
			List.of("name"),
			List.of(List.of("Alice")),
			1
		);
		Map<String, Object> planJson = planJson("Limit", 10, 12.5);
		when(postgresJdbcClient.readSchema(CONNECTION)).thenReturn(schemaSnapshot());
		when(ollamaChatClient.isEnabled()).thenReturn(true);
		when(ollamaChatClient.generateSql("Show employees", schemaSnapshot(), 10)).thenReturn(generatedSql);
		when(postgresJdbcClient.executeReadOnlyQuery(CONNECTION, generatedSql, 10)).thenReturn(queryResult);
		when(postgresJdbcClient.explainQuery(CONNECTION, generatedSql)).thenReturn(planJson);
		when(ollamaChatClient.explainResult(eq("Show employees"), eq(generatedSql), eq(queryResult), any()))
			.thenReturn("Returned employee names.");

		AnalyzeSqlResponse response = service.analyze(new AnalyzeSqlRequest(
			CONNECTION,
			"Show employees",
			true,
			10
		));

		assertEquals(generatedSql, response.generatedSql());
		assertEquals(planJson, response.planJson());
		assertEquals("Returned employee names.", response.resultExplanation());
		assertTrue(response.warnings().isEmpty());
		verify(sqlSafetyValidator).validateReadOnly(generatedSql);
	}

	@Test
	void fallsBackToHeuristicSqlWhenOptionalOllamaIsUnavailable() {
		QueryResultData queryResult = new QueryResultData(
			List.of("total_count"),
			List.of(List.of(2)),
			1
		);
		Map<String, Object> planJson = planJson("Aggregate", 1, 8.0);
		when(postgresJdbcClient.readSchema(CONNECTION)).thenReturn(schemaSnapshot());
		when(ollamaChatClient.isEnabled()).thenReturn(true);
		when(ollamaChatClient.isRequired()).thenReturn(false);
		when(ollamaChatClient.generateSql("How many employees", schemaSnapshot(), 20))
			.thenThrow(new ServiceUnavailableException("Ollama is down."));
		when(postgresJdbcClient.executeReadOnlyQuery(CONNECTION, "SELECT COUNT(*) AS total_count FROM \"public\".\"employees\"", 20))
			.thenReturn(queryResult);
		when(postgresJdbcClient.explainQuery(CONNECTION, "SELECT COUNT(*) AS total_count FROM \"public\".\"employees\""))
			.thenReturn(planJson);

		AnalyzeSqlResponse response = service.analyze(new AnalyzeSqlRequest(
			CONNECTION,
			"How many employees",
			true,
			20
		));

		assertEquals("SELECT COUNT(*) AS total_count FROM \"public\".\"employees\"", response.generatedSql());
		assertFalse(response.warnings().isEmpty());
		assertTrue(response.warnings().stream().anyMatch(warning -> warning.contains("Fallback generation")));
		assertTrue(response.warnings().stream().anyMatch(warning -> warning.contains("deterministic fallback")));
		assertEquals(planJson, response.planJson());
	}

	@Test
	void rejectsGenerationWhenSchemaHasNoTables() {
		when(postgresJdbcClient.readSchema(CONNECTION)).thenReturn(emptySchemaSnapshot());

		assertThrows(UnprocessableEntityException.class, () -> service.analyze(new AnalyzeSqlRequest(
			CONNECTION,
			"Show employees",
			true,
			10
		)));

		verifyNoInteractions(sqlSafetyValidator);
	}

	@Test
	void propagatesRequiredOllamaFailure() {
		when(postgresJdbcClient.readSchema(CONNECTION)).thenReturn(schemaSnapshot());
		when(ollamaChatClient.isEnabled()).thenReturn(true);
		when(ollamaChatClient.isRequired()).thenReturn(true);
		when(ollamaChatClient.generateSql("Show employees", schemaSnapshot(), 10))
			.thenThrow(new ServiceUnavailableException("Ollama is required."));

		assertThrows(ServiceUnavailableException.class, () -> service.analyze(new AnalyzeSqlRequest(
			CONNECTION,
			"Show employees",
			true,
			10
		)));
	}

	private PostgresJdbcClient.SchemaSnapshot schemaSnapshot() {
		SchemaSummary summary = new SchemaSummary(
			true,
			List.of("public.employees"),
			List.of("public.employees.id"),
			List.of("public.employees:employees_pkey"),
			"postgresql"
		);
		return new PostgresJdbcClient.SchemaSnapshot(
			summary,
			List.of(new PostgresJdbcClient.TableRef("public", "employees")),
			Map.of("public.employees", List.of("age")),
			Map.of("public.employees", List.of("id", "name", "age"))
		);
	}

	private PostgresJdbcClient.SchemaSnapshot emptySchemaSnapshot() {
		return new PostgresJdbcClient.SchemaSnapshot(
			new SchemaSummary(false, List.of(), List.of(), List.of(), "postgresql"),
			List.of(),
			Map.of(),
			Map.of()
		);
	}

	private Map<String, Object> planJson(String nodeType, int planRows, double totalCost) {
		return Map.of(
			"Plan", Map.of(
				"Node Type", nodeType,
				"Plan Rows", planRows,
				"Total Cost", totalCost
			)
		);
	}
}
