package ru.polytex.sqlassistant;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import ru.polytex.sqlassistant.controller.SqlController;
import ru.polytex.sqlassistant.dto.AnalyzeSqlResponse;
import ru.polytex.sqlassistant.dto.IndexRecommendation;
import ru.polytex.sqlassistant.dto.OptimizeSqlResponse;
import ru.polytex.sqlassistant.dto.PlanFinding;
import ru.polytex.sqlassistant.dto.QueryResultData;
import ru.polytex.sqlassistant.dto.SchemaSummary;
import ru.polytex.sqlassistant.exception.ServiceUnavailableException;
import ru.polytex.sqlassistant.exception.UnprocessableEntityException;
import ru.polytex.sqlassistant.exception.UnsafeSqlException;
import ru.polytex.sqlassistant.service.PostgresJdbcClient;
import ru.polytex.sqlassistant.service.SqlAnalysisService;
import ru.polytex.sqlassistant.service.SqlOptimizationService;

@WebMvcTest(controllers = SqlController.class)
class SqlControllerTest {

	@Autowired
	private MockMvc mockMvc;

	@MockitoBean
	private SqlAnalysisService sqlAnalysisService;

	@MockitoBean
	private SqlOptimizationService sqlOptimizationService;

	@MockitoBean
	private PostgresJdbcClient postgresJdbcClient;

	@Test
	void connectReturnsSuccessMessage() throws Exception {
		when(postgresJdbcClient.readSchema(any())).thenReturn(new PostgresJdbcClient.SchemaSnapshot(
			new SchemaSummary(
				true,
				List.of("public.employees"),
				List.of("public.employees.id"),
				List.of("public.employees:employees_pkey"),
				"postgresql"
			),
			List.of(),
			Map.of(),
			Map.of()
		));

		mockMvc.perform(post("/sql/connect")
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "host": "localhost",
					  "port": 5432,
					  "database": "postgres",
					  "username": "postgres",
					  "password": "postgres"
					}
					"""))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.connected").value(true))
			.andExpect(jsonPath("$.database").value("postgres"))
			.andExpect(jsonPath("$.schema_summary.source").value("postgresql"));
	}

	@Test
	void connectReturnsServiceUnavailableWhenDatabaseDown() throws Exception {
		doThrow(new ServiceUnavailableException("Cannot connect to PostgreSQL."))
			.when(postgresJdbcClient)
			.testConnection(any());

		mockMvc.perform(post("/sql/connect")
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "host": "localhost",
					  "port": 5432,
					  "database": "postgres",
					  "username": "postgres",
					  "password": "postgres"
					}
					"""))
			.andExpect(status().isServiceUnavailable())
			.andExpect(jsonPath("$.message").value("Cannot connect to PostgreSQL."));
	}

	@Test
	void analyzeReturnsPayload() throws Exception {
		AnalyzeSqlResponse response = new AnalyzeSqlResponse(
			new SchemaSummary(
				true,
				List.of("public.employees"),
				List.of("public.employees.id"),
				List.of("public.employees:employees_pkey"),
				"postgresql"
			),
			"SELECT COUNT(*) AS total_count FROM \"public\".\"employees\"",
			new QueryResultData(List.of("total_count"), List.of(List.of(15)), 1),
			"Query executed successfully against PostgreSQL. Returned 1 row(s).",
			Map.of(
				"Plan", Map.of(
					"Node Type", "Aggregate",
					"Plan Rows", 1,
					"Total Cost", 10.0
				)
			),
			List.of()
		);
		when(sqlAnalysisService.analyze(any())).thenReturn(response);

		mockMvc.perform(post("/sql/analyze")
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "connection": {
					    "host": "localhost",
					    "port": 5432,
					    "database": "postgres",
					    "username": "postgres",
					    "password": "postgres"
					  },
					  "question": "Show employees count",
					  "include_plan": true
					}
					"""))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.generated_sql").exists())
			.andExpect(jsonPath("$.query_result.row_count").value(1))
			.andExpect(jsonPath("$.plan_json.Plan['Node Type']").value("Aggregate"))
			.andExpect(jsonPath("$.schema_summary.source").value("postgresql"));
	}

	@Test
	void analyzeReturnsBadRequestForInvalidPayload() throws Exception {
		mockMvc.perform(post("/sql/analyze")
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "connection": {
					    "host": "",
					    "port": 70000,
					    "database": "postgres",
					    "username": "postgres",
					    "password": "postgres"
					  },
					  "question": "",
					  "row_limit": 101
					}
					"""))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.message").exists());
	}

	@Test
	void analyzeReturnsUnprocessableEntityWhenServiceCannotGenerateSql() throws Exception {
		when(sqlAnalysisService.analyze(any()))
			.thenThrow(new UnprocessableEntityException("Cannot generate SQL because no user tables were found in PostgreSQL."));

		mockMvc.perform(post("/sql/analyze")
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "connection": {
					    "host": "localhost",
					    "port": 5432,
					    "database": "postgres",
					    "username": "postgres",
					    "password": "postgres"
					  },
					  "question": "Show employees",
					  "include_plan": true,
					  "row_limit": 20
					}
					"""))
			.andExpect(status().isUnprocessableEntity())
			.andExpect(jsonPath("$.message").value("Cannot generate SQL because no user tables were found in PostgreSQL."));
	}

	@Test
	void optimizeRejectsUnsafeSql() throws Exception {
		when(sqlOptimizationService.optimize(any()))
			.thenThrow(new UnsafeSqlException("Only SELECT and WITH statements are allowed."));

		mockMvc.perform(post("/sql/optimize")
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "connection": {
					    "host": "localhost",
					    "port": 5432,
					    "database": "postgres",
					    "username": "postgres",
					    "password": "postgres"
					  },
					  "sql": "DELETE FROM employees",
					  "include_index_advice": true
					}
					"""))
			.andExpect(status().isForbidden())
			.andExpect(jsonPath("$.message").value("Only SELECT and WITH statements are allowed."));
	}

	@Test
	void optimizeReturnsBadRequestForMalformedJson() throws Exception {
		mockMvc.perform(post("/sql/optimize")
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "connection": {
					    "host": "localhost"
					  },
					  "sql":
					}
					"""))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.message").value("Request body contains malformed JSON."));
	}

	@Test
	void optimizeReturnsPlanAndWarnings() throws Exception {
		OptimizeSqlResponse response = new OptimizeSqlResponse(
			"SELECT * FROM employees ORDER BY created_at",
			"SELECT * FROM employees ORDER BY created_at",
			Map.of(
				"Plan", Map.of(
					"Node Type", "Sort",
					"Plan Rows", 10,
					"Total Cost", 42.0
				)
			),
			List.of(
				new PlanFinding(
					"SORT_NODE",
					"warning",
					"Sort node detected",
					"Query plan contains an explicit Sort node. Sorting can become expensive on large result sets.",
					null,
					null
				)
			),
			"Top node: Sort, estimated rows: 10, total cost: 42.0, key signals: Sort node detected, warnings: 1, index recommendations: 1.",
			"Top node: Sort, estimated rows: 10, total cost: 42.0, warnings: 1, index recommendations: 1.",
			false,
			List.of(
				new IndexRecommendation(
					"employees",
					List.of(),
					"Sequential scan detected in execution plan. Review WHERE/JOIN columns and existing indexes."
				)
			),
			"Query is read-only but PostgreSQL EXPLAIN found optimization opportunities.",
			List.of("ORDER BY without LIMIT can become expensive on large datasets."),
			new SchemaSummary(
				true,
				List.of("public.employees"),
				List.of("public.employees.id"),
				List.of("public.employees:employees_pkey"),
				"postgresql"
			)
		);
		when(sqlOptimizationService.optimize(any())).thenReturn(response);

		mockMvc.perform(post("/sql/optimize")
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "connection": {
					    "host": "localhost",
					    "port": 5432,
					    "database": "postgres",
					    "username": "postgres",
					    "password": "postgres"
					  },
					  "sql": "SELECT * FROM employees ORDER BY created_at",
					  "include_index_advice": true
					}
					"""))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.plan_json.Plan['Node Type']").value("Sort"))
			.andExpect(jsonPath("$.findings[0].code").value("SORT_NODE"))
			.andExpect(jsonPath("$.analysis_summary").exists())
			.andExpect(jsonPath("$.llm_assisted").value(false))
			.andExpect(jsonPath("$.warnings[0]").exists())
			.andExpect(jsonPath("$.index_recommendations[0].table_name").value("employees"))
			.andExpect(jsonPath("$.schema_summary.source").value("postgresql"));
	}
}
