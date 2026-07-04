package ru.polytex.sqlassistant.controller;

import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import ru.polytex.sqlassistant.dto.AnalyzeSqlRequest;
import ru.polytex.sqlassistant.dto.AnalyzeSqlResponse;
import ru.polytex.sqlassistant.dto.ConnectionDetails;
import ru.polytex.sqlassistant.dto.ConnectionStatusResponse;
import ru.polytex.sqlassistant.dto.OptimizeSqlRequest;
import ru.polytex.sqlassistant.dto.OptimizeSqlResponse;
import ru.polytex.sqlassistant.service.PostgresJdbcClient;
import ru.polytex.sqlassistant.service.SqlAnalysisService;
import ru.polytex.sqlassistant.service.SqlOptimizationService;

/**
 * Принимает HTTP-запросы для подключения, анализа и оптимизации SQL
 */
@RestController
@RequestMapping("/sql")
public class SqlController {

	private final SqlAnalysisService sqlAnalysisService;
	private final SqlOptimizationService sqlOptimizationService;
	private final PostgresJdbcClient postgresJdbcClient;

	public SqlController(
		SqlAnalysisService sqlAnalysisService,
		SqlOptimizationService sqlOptimizationService,
		PostgresJdbcClient postgresJdbcClient
	) {
		this.sqlAnalysisService = sqlAnalysisService;
		this.sqlOptimizationService = sqlOptimizationService;
		this.postgresJdbcClient = postgresJdbcClient;
	}

	/**
	 * Проверяет доступность подключения к PostgreSQL
	 */
	@PostMapping("/connect")
	public ConnectionStatusResponse connect(@Valid @RequestBody ConnectionDetails request) {
		postgresJdbcClient.testConnection(request);
		PostgresJdbcClient.SchemaSnapshot schemaSnapshot = postgresJdbcClient.readSchema(request);
		return new ConnectionStatusResponse(
			true,
			request.database(),
			"Successfully connected to database " + request.database() + ".",
			schemaSnapshot.summary()
		);
	}

	/**
	 * Запускает анализ вопроса и выполнение сгенерированного SQL
	 */
	@PostMapping("/analyze")
	public AnalyzeSqlResponse analyze(@Valid @RequestBody AnalyzeSqlRequest request) {
		return sqlAnalysisService.analyze(request);
	}

	/**
	 * Запускает анализ и оптимизацию готового SQL-запроса
	 */
	@PostMapping("/optimize")
	public OptimizeSqlResponse optimize(@Valid @RequestBody OptimizeSqlRequest request) {
		return sqlOptimizationService.optimize(request);
	}
}
