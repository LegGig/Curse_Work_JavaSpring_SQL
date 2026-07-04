package ru.polytex.sqlassistant.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import ru.polytex.sqlassistant.dto.IndexRecommendation;
import ru.polytex.sqlassistant.dto.PlanFinding;
import ru.polytex.sqlassistant.dto.QueryResultData;
import ru.polytex.sqlassistant.dto.SchemaSummary;
import ru.polytex.sqlassistant.exception.ServiceUnavailableException;

/**
 * Инкапсулирует HTTP-взаимодействие с локальной моделью Ollama
 */
@Component
public class OllamaChatClient {

	private static final int MAX_TABLES_IN_PROMPT = 20;
	private static final int MAX_COLUMNS_PER_TABLE = 25;
	private static final int MAX_ROWS_IN_PROMPT = 5;
	private static final int MAX_HINT_COLUMNS_PER_TABLE = 6;

	private final ObjectMapper objectMapper;
	private final HttpClient httpClient;
	private final URI chatEndpoint;
	private final String model;
	private final boolean enabled;
	private final boolean required;
	private final int requestTimeoutSeconds;
	private final double temperature;

	public OllamaChatClient(
		ObjectMapper objectMapper,
		@Value("${sql-assistant.ollama.base-url:http://localhost:11434}") String baseUrl,
		@Value("${sql-assistant.ollama.model:qwen2.5:7b}") String model,
		@Value("${sql-assistant.ollama.enabled:true}") boolean enabled,
		@Value("${sql-assistant.ollama.required:false}") boolean required,
		@Value("${sql-assistant.ollama.timeout-seconds:20}") int requestTimeoutSeconds,
		@Value("${sql-assistant.ollama.temperature:0.1}") double temperature
	) {
		this.objectMapper = objectMapper;
		this.model = model;
		this.enabled = enabled;
		this.required = required;
		this.requestTimeoutSeconds = requestTimeoutSeconds;
		this.temperature = temperature;
		this.httpClient = HttpClient.newBuilder()
			.connectTimeout(Duration.ofSeconds(Math.max(1, requestTimeoutSeconds)))
			.build();
		this.chatEndpoint = URI.create(normalizeBaseUrl(baseUrl) + "/api/chat");
	}

	/**
	 * Возвращает признак включенной интеграции с Ollama
	 */
	public boolean isEnabled() {
		return enabled;
	}

	/**
	 * Возвращает признак обязательности Ollama для выполнения сценария
	 */
	public boolean isRequired() {
		return required;
	}

	/**
	 * Просит модель сгенерировать SQL по вопросу и снимку схемы
	 */
	public String generateSql(
		String question,
		PostgresJdbcClient.SchemaSnapshot schemaSnapshot,
		int rowLimit
	) {
		if (!enabled) {
			return null;
		}

		String systemPrompt = """
			You are a PostgreSQL SQL generator.
			Return exactly one SQL query and nothing else.
			Constraints:
			- Read-only only: SELECT or WITH.
			- No INSERT, UPDATE, DELETE, DDL, transaction commands.
			- No semicolon.
			- Use only columns and tables from provided schema.
			- Prefer explicit column lists over SELECT * when possible.
			- Prefer business-readable output over internal identifiers when the user asks for names, titles, labels, addresses or other descriptive fields.
			- Do not return raw surrogate keys or foreign-key IDs unless the user explicitly asks for IDs.
			- If the requested entity is referenced through an ID column, join the related table and select descriptive text columns such as name, full_name, title, label or address.
			- When a table contains both *_id and descriptive columns, prefer the descriptive columns in SELECT output.
			- Use clear column aliases when they improve readability for the user.
			- Keep result practical for preview; if no LIMIT is present add LIMIT %d.
			""".formatted(rowLimit);

		String userPrompt = """
			User question:
			%s

			Preferred output style:
			- Show meaningful descriptive values instead of IDs whenever possible
			- If needed, join referenced tables to resolve human-readable names

			PostgreSQL schema snapshot:
			%s
			""".formatted(question.strip(), buildSchemaDigest(schemaSnapshot));

		String rawContent = callChat(systemPrompt, userPrompt);
		return normalizeSql(rawContent);
	}

	/**
	 * Просит модель объяснить результат выполнения SQL
	 */
	public String explainResult(
		String question,
		String sql,
		QueryResultData queryResult,
		String planSummary
	) {
		if (!enabled) {
			return null;
		}

		String systemPrompt = """
			You explain SQL result sets in concise plain language for analytics users.
			Do not invent data not present in the provided sample.
			Keep explanation under 120 words.
			""";

		String userPrompt = """
			Question:
			%s

			SQL:
			%s

			Columns: %s
			Row count: %d
			Sample rows (first up to %d): %s
			Plan summary: %s
			""".formatted(
			question.strip(),
			sql,
			queryResult.columns(),
			queryResult.rowCount(),
			MAX_ROWS_IN_PROMPT,
			truncateRows(queryResult.rows(), MAX_ROWS_IN_PROMPT),
			planSummary == null ? "not requested" : planSummary
		);

		String rawContent = callChat(systemPrompt, userPrompt);
		return rawContent.strip();
	}

	/**
	 * Просит модель предложить оптимизированную версию SQL и краткое резюме
	 */
	public OptimizationAdvice suggestOptimization(
		String originalSql,
		Map<String, Object> planJson,
		List<PlanFinding> findings,
		List<IndexRecommendation> recommendations,
		List<String> warnings,
		SchemaSummary schemaSummary,
		String optimizationSummary
	) {
		if (!enabled) {
			return null;
		}

		String systemPrompt = """
			You are a PostgreSQL performance assistant.
			Return STRICT JSON object with keys:
			optimized_sql (string),
			optimization_summary (string),
			optimization_verdict (string).
			Rules:
			- optimized_sql must be read-only SELECT/WITH and semicolon-free.
			- If no meaningful rewrite is needed, return the original SQL unchanged.
			- Keep optimization_summary concise and concrete.
			- Base conclusions on the provided explain findings and compact plan digest, not on guesses.
			- If the main issue looks like indexing rather than SQL shape, keep the SQL close to the original and say that explicitly.
			- optimization_summary must describe only changes that are explicitly present in optimized_sql.
			- Do not claim that LIMIT, WHERE, ORDER BY, JOIN, column selection, aliases or filters were changed unless the final optimized_sql clearly contains that change.
			- If optimized_sql is identical or nearly identical to the original SQL, say that no meaningful SQL rewrite was applied.
			- Never say "added LIMIT" unless optimized_sql contains a LIMIT clause.
			- Never say "removed SELECT *" unless optimized_sql no longer contains SELECT * while the original SQL did.
			- Never say that sorting was removed unless ORDER BY is actually removed from optimized_sql.
			- If explain findings suggest indexing opportunities, mention them actively in optimization_summary even when SQL rewrite is minimal.
			- When suggesting an index, be specific: mention the table, the candidate column or columns, and why that index may help this query.
			- Prefer concrete wording such as "consider an index on payment(flatid)" over generic advice like "add indexes".
			- If the main improvement is indexing rather than SQL rewrite, say that explicitly in optimization_verdict and optimization_summary.
			- Use the provided index recommendations and technical findings as the primary source for index advice.
			""";

		String userPrompt = """
			Original SQL:
			%s

			Deterministic optimization summary:
			%s

			Compact plan digest:
			%s

			Technical findings:
			%s

			Detected index recommendations:
			%s

			Schema hints:
			%s

			Warnings:
			%s
			""".formatted(
			originalSql,
			optimizationSummary,
			buildPlanDigest(planJson),
			buildFindingsDigest(findings),
			recommendations,
			buildSchemaHintDigest(schemaSummary),
			warnings
		);

		String rawContent = callChat(systemPrompt, userPrompt);
		JsonNode json = parseJsonPayload(rawContent);
		String optimizedSql = normalizeSql(json.path("optimized_sql").asText(originalSql));
		String summary = json.path("optimization_summary").asText("").strip();
		String verdict = json.path("optimization_verdict").asText("").strip();

		if (summary.isBlank()) {
			summary = "Optimization summary is unavailable from Ollama output.";
		}
		if (verdict.isBlank()) {
			verdict = "Optimization verdict is unavailable from Ollama output.";
		}
		return new OptimizationAdvice(optimizedSql, summary, verdict);
	}

	/**
	 * Выполняет HTTP-запрос к Ollama и возвращает текст ответа модели
	 */
	private String callChat(String systemPrompt, String userPrompt) {
		try {
			Map<String, Object> payload = new LinkedHashMap<>();
			payload.put("model", model);
			payload.put("stream", false);
			payload.put("options", Map.of("temperature", temperature));
			payload.put("messages", List.of(
				Map.of("role", "system", "content", systemPrompt),
				Map.of("role", "user", "content", userPrompt)
			));

			// Используем нестриминговый режим, чтобы получить целиком готовый JSON-ответ от Ollama
			HttpRequest request = HttpRequest.newBuilder(chatEndpoint)
				.timeout(Duration.ofSeconds(Math.max(1, requestTimeoutSeconds)))
				.header("Content-Type", "application/json")
				.POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(payload)))
				.build();

			HttpResponse<String> response = httpClient.send(
				request,
				HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8)
			);

			if (response.statusCode() >= 400) {
				throw new ServiceUnavailableException(
					"Ollama HTTP error %d: %s".formatted(response.statusCode(), response.body())
				);
			}

			JsonNode root = objectMapper.readTree(response.body());
			String content = root.path("message").path("content").asText("").strip();
			if (!content.isBlank()) {
				return content;
			}

			String error = root.path("error").asText("").strip();
			if (!error.isBlank()) {
				throw new ServiceUnavailableException("Ollama error: " + error);
			}

			throw new ServiceUnavailableException("Ollama returned an empty response.");
		} catch (ServiceUnavailableException exception) {
			throw exception;
		} catch (InterruptedException exception) {
			Thread.currentThread().interrupt();
			throw new ServiceUnavailableException("Ollama request was interrupted.", exception);
		} catch (Exception exception) {
			throw new ServiceUnavailableException("Ollama request failed.", exception);
		}
	}

	/**
	 * Очищает SQL от markdown-оберток и завершающей точки с запятой
	 */
	private String normalizeSql(String rawSql) {
		String candidate = rawSql.strip();

		if (candidate.startsWith("```")) {
			candidate = candidate.replaceFirst("^```[a-zA-Z]*\\s*", "");
			candidate = candidate.replaceFirst("\\s*```\\s*$", "");
		}

		candidate = candidate.replaceFirst("(?i)^sql\\s*:\\s*", "");
		candidate = candidate.strip();

		int semicolonIndex = candidate.indexOf(';');
		if (semicolonIndex >= 0) {
			candidate = candidate.substring(0, semicolonIndex).strip();
		}

		return candidate;
	}

	/**
	 * Извлекает JSON-объект из текстового ответа модели
	 */
	private JsonNode parseJsonPayload(String rawContent) {
		String payload = rawContent.strip();
		if (payload.startsWith("```")) {
			payload = payload.replaceFirst("^```[a-zA-Z]*\\s*", "");
			payload = payload.replaceFirst("\\s*```\\s*$", "");
		}

		int firstBrace = payload.indexOf('{');
		int lastBrace = payload.lastIndexOf('}');
		if (firstBrace >= 0 && lastBrace > firstBrace) {
			payload = payload.substring(firstBrace, lastBrace + 1);
		}

		try {
			return objectMapper.readTree(payload);
		} catch (Exception exception) {
			throw new ServiceUnavailableException("Ollama returned malformed JSON payload.", exception);
		}
	}

	/**
	 * Сжимает схему базы данных до компактного вида для prompt-а
	 */
	private String buildSchemaDigest(PostgresJdbcClient.SchemaSnapshot schemaSnapshot) {
		List<String> lines = new ArrayList<>();
		List<PostgresJdbcClient.TableRef> tables = schemaSnapshot.tables();
		int tablesLimit = Math.min(tables.size(), MAX_TABLES_IN_PROMPT);

		for (int index = 0; index < tablesLimit; index++) {
			PostgresJdbcClient.TableRef tableRef = tables.get(index);
			String tableName = tableRef.qualifiedName();
			List<String> columns = schemaSnapshot.columnsByTable().getOrDefault(tableName, List.of());
			List<String> previewColumns = columns.size() > MAX_COLUMNS_PER_TABLE
				? columns.subList(0, MAX_COLUMNS_PER_TABLE)
				: columns;

			String suffix = columns.size() > MAX_COLUMNS_PER_TABLE
				? " ... +" + (columns.size() - MAX_COLUMNS_PER_TABLE) + " columns"
				: "";
			List<String> descriptiveColumns = pickDescriptiveColumns(columns);
			List<String> identifierColumns = pickIdentifierColumns(columns);

			lines.add("- %s(%s%s)".formatted(tableName, String.join(", ", previewColumns), suffix));
			if (!descriptiveColumns.isEmpty()) {
				lines.add("  descriptive columns: " + String.join(", ", descriptiveColumns));
			}
			if (!identifierColumns.isEmpty()) {
				lines.add("  id-like columns: " + String.join(", ", identifierColumns));
			}
		}

		if (tables.size() > MAX_TABLES_IN_PROMPT) {
			lines.add("- ... +" + (tables.size() - MAX_TABLES_IN_PROMPT) + " more tables");
		}

		if (lines.isEmpty()) {
			return "No user tables found.";
		}
		return String.join("\n", lines);
	}

	/**
	 * Сжимает верхний уровень плана и важные сигналы до компактного текста для prompt-а оптимизации
	 */
	private String buildPlanDigest(Map<String, Object> planJson) {
		Object planObject = planJson.get("Plan");
		if (!(planObject instanceof Map<?, ?> rootPlan)) {
			return "Plan digest is unavailable.";
		}

		List<String> parts = new ArrayList<>();
		parts.add("top node=" + String.valueOf(rootPlan.get("Node Type")));
		parts.add("plan rows=" + String.valueOf(rootPlan.get("Plan Rows")));
		parts.add("total cost=" + String.valueOf(rootPlan.get("Total Cost")));

		Object relationName = rootPlan.get("Relation Name");
		if (relationName != null) {
			parts.add("relation=" + relationName);
		}

		Object filter = rootPlan.get("Filter");
		if (filter != null) {
			parts.add("filter=" + filter);
		}

		Object indexCond = rootPlan.get("Index Cond");
		if (indexCond != null) {
			parts.add("index cond=" + indexCond);
		}

		Object hashCond = rootPlan.get("Hash Cond");
		if (hashCond != null) {
			parts.add("hash cond=" + hashCond);
		}

		Object joinFilter = rootPlan.get("Join Filter");
		if (joinFilter != null) {
			parts.add("join filter=" + joinFilter);
		}

		return String.join("; ", parts);
	}

	/**
	 * Сжимает структурированные findings до компактного explain-контекста для модели
	 */
	private String buildFindingsDigest(List<PlanFinding> findings) {
		if (findings == null || findings.isEmpty()) {
			return "No technical findings.";
		}

		List<String> lines = new ArrayList<>();
		int limit = Math.min(findings.size(), 8);
		for (int index = 0; index < limit; index++) {
			PlanFinding finding = findings.get(index);
			String suffix = finding.expression() == null || finding.expression().isBlank()
				? ""
				: " | expression=" + finding.expression();
			String relation = finding.relationName() == null || finding.relationName().isBlank()
				? ""
				: " | relation=" + finding.relationName();
			lines.add("- [%s] %s%s%s".formatted(
				finding.severity(),
				finding.title(),
				relation,
				suffix
			));
		}
		return String.join("\n", lines);
	}

	/**
	 * Сжимает schema summary до набора подсказок для оптимизации
	 */
	private String buildSchemaHintDigest(SchemaSummary schemaSummary) {
		if (schemaSummary == null) {
			return "No schema hints.";
		}

		List<String> lines = new ArrayList<>();
		if (schemaSummary.tables() != null && !schemaSummary.tables().isEmpty()) {
			lines.add("tables: " + String.join(", ", schemaSummary.tables().stream().limit(10).toList()));
		}
		if (schemaSummary.keyColumns() != null && !schemaSummary.keyColumns().isEmpty()) {
			lines.add("key columns: " + String.join(", ", schemaSummary.keyColumns().stream().limit(10).toList()));
		}
		if (schemaSummary.indexes() != null && !schemaSummary.indexes().isEmpty()) {
			lines.add("indexes: " + String.join(", ", schemaSummary.indexes().stream().limit(10).toList()));
		}

		return lines.isEmpty() ? "No schema hints." : String.join("\n", lines);
	}

	/**
	 * Выделяет колонки, которые с высокой вероятностью подходят для человеко-читаемого вывода
	 */
	private List<String> pickDescriptiveColumns(List<String> columns) {
		List<String> descriptiveColumns = new ArrayList<>();
		for (String column : columns) {
			String normalized = column.toLowerCase();
			if (normalized.equals("name")
				|| normalized.equals("title")
				|| normalized.equals("label")
				|| normalized.equals("address")
				|| normalized.equals("description")
				|| normalized.equals("fullname")
				|| normalized.equals("full_name")
				|| normalized.equals("display_name")
				|| normalized.equals("short_name")
				|| normalized.equals("first_name")
				|| normalized.equals("last_name")
				|| normalized.endsWith("_name")
				|| normalized.endsWith("_title")
				|| normalized.endsWith("_label")
				|| normalized.endsWith("_address")) {
				descriptiveColumns.add(column);
			}
			if (descriptiveColumns.size() >= MAX_HINT_COLUMNS_PER_TABLE) {
				break;
			}
		}
		return descriptiveColumns;
	}

	/**
	 * Выделяет колонки, которые похожи на внутренние идентификаторы и внешние ключи
	 */
	private List<String> pickIdentifierColumns(List<String> columns) {
		List<String> identifierColumns = new ArrayList<>();
		for (String column : columns) {
			String normalized = column.toLowerCase();
			if (normalized.equals("id") || normalized.endsWith("_id") || normalized.endsWith("id")) {
				identifierColumns.add(column);
			}
			if (identifierColumns.size() >= MAX_HINT_COLUMNS_PER_TABLE) {
				break;
			}
		}
		return identifierColumns;
	}

	/**
	 * Ограничивает число строк примера для prompt-а модели
	 */
	private List<List<Object>> truncateRows(List<List<Object>> rows, int maxRows) {
		if (rows.size() <= maxRows) {
			return rows;
		}
		return rows.subList(0, maxRows);
	}

	/**
	 * Удаляет завершающие слеши из базового URL Ollama
	 */
	private String normalizeBaseUrl(String baseUrl) {
		String normalized = baseUrl.strip();
		while (normalized.endsWith("/")) {
			normalized = normalized.substring(0, normalized.length() - 1);
		}
		return normalized;
	}

	/**
	 * Хранит результат оптимизационного ответа от Ollama
	 */
	public record OptimizationAdvice(
		String optimizedSql,
		String optimizationSummary,
		String optimizationVerdict
	) {
	}
}
