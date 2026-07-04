package ru.polytex.sqlassistant.service;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;
import ru.polytex.sqlassistant.dto.IndexRecommendation;
import ru.polytex.sqlassistant.dto.OptimizeSqlRequest;
import ru.polytex.sqlassistant.dto.OptimizeSqlResponse;
import ru.polytex.sqlassistant.dto.PlanFinding;
import ru.polytex.sqlassistant.dto.SchemaSummary;
import ru.polytex.sqlassistant.exception.ServiceUnavailableException;

/**
 * Выполняет анализ плана SQL-запроса и формирует рекомендации по оптимизации
 */
@Service
public class JdbcSqlOptimizationService implements SqlOptimizationService {

	private final SqlSafetyValidator sqlSafetyValidator;
	private final PostgresJdbcClient postgresJdbcClient;
	private final OllamaChatClient ollamaChatClient;
	private final ExplainPlanAnalyzer explainPlanAnalyzer;

	public JdbcSqlOptimizationService(
		SqlSafetyValidator sqlSafetyValidator,
		PostgresJdbcClient postgresJdbcClient,
		OllamaChatClient ollamaChatClient,
		ExplainPlanAnalyzer explainPlanAnalyzer
	) {
		this.sqlSafetyValidator = sqlSafetyValidator;
		this.postgresJdbcClient = postgresJdbcClient;
		this.ollamaChatClient = ollamaChatClient;
		this.explainPlanAnalyzer = explainPlanAnalyzer;
	}

	/**
	 * Строит EXPLAIN-план, собирает предупреждения и подготавливает оптимизированный ответ
	 */
	@Override
	public OptimizeSqlResponse optimize(OptimizeSqlRequest request) {
		String normalizedSql = request.sql().strip();
		sqlSafetyValidator.validateReadOnly(normalizedSql);
		SchemaSummary schemaSummary = postgresJdbcClient.readSchema(request.connection()).summary();
		Map<String, Object> planJson = postgresJdbcClient.explainQuery(request.connection(), normalizedSql);
		QueryPlanAnalysis planAnalysis = explainPlanAnalyzer.analyze(
			normalizedSql,
			planJson,
			request.isIndexAdviceIncluded()
		);
		List<PlanFinding> findings = planAnalysis.findings();
		List<String> warnings = new ArrayList<>(planAnalysis.warnings());
		List<IndexRecommendation> recommendations = planAnalysis.indexRecommendations();
		String analysisSummary = planAnalysis.summary();

		String optimizedSql = normalizedSql;
		String optimizationSummary = "Model-based optimization was not applied. Review backend analysis, technical findings, and index recommendations.";
		String verdict = recommendations.isEmpty() && warnings.isEmpty()
			? "Deterministic analysis did not detect obvious optimization issues."
			: "Deterministic analysis found optimization opportunities. Review technical findings and index recommendations.";
		boolean llmAssisted = false;

		if (ollamaChatClient.isEnabled()) {
			try {
				OllamaChatClient.OptimizationAdvice advice = ollamaChatClient.suggestOptimization(
					normalizedSql,
					planJson,
					findings,
					recommendations,
					warnings,
					schemaSummary,
					analysisSummary
				);
				if (advice != null) {
					optimizedSql = advice.optimizedSql();
					sqlSafetyValidator.validateReadOnly(optimizedSql);
					optimizationSummary = advice.optimizationSummary();
					verdict = advice.optimizationVerdict();
					llmAssisted = true;
				}
			} catch (ServiceUnavailableException exception) {
				if (ollamaChatClient.isRequired()) {
					throw exception;
				}
				warnings.add("Ollama optimization is unavailable: " + sanitizeWarning(exception.getMessage()));
			} catch (RuntimeException exception) {
				if (ollamaChatClient.isRequired()) {
					throw new ServiceUnavailableException("Ollama SQL optimization failed.", exception);
				}
				warnings.add("Ollama optimization failed. Heuristic optimization summary was used.");
			}
		}

		return new OptimizeSqlResponse(
			normalizedSql,
			optimizedSql,
			planJson,
			findings,
			analysisSummary,
			optimizationSummary,
			llmAssisted,
			recommendations,
			verdict,
			warnings,
			schemaSummary
		);
	}

	/**
	 * Очищает текст предупреждения от переводов строк и табуляции
	 */
	private String sanitizeWarning(String message) {
		if (message == null || message.isBlank()) {
			return "unknown reason.";
		}
		return message.replaceAll("[\\r\\n\\t]+", " ").strip();
	}
}
