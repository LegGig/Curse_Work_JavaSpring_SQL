package ru.polytex.sqlassistant.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.sql.Array;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.temporal.Temporal;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;
import ru.polytex.sqlassistant.dto.ConnectionDetails;
import ru.polytex.sqlassistant.dto.QueryResultData;
import ru.polytex.sqlassistant.dto.SchemaSummary;
import ru.polytex.sqlassistant.exception.ServiceUnavailableException;
import ru.polytex.sqlassistant.exception.UnprocessableEntityException;

/**
 * Выполняет прямое JDBC-взаимодействие с PostgreSQL
 */
@Component
public class PostgresJdbcClient {

	private static final int SCHEMA_ITEM_LIMIT = 200;

	private static final String TABLES_SQL = """
		SELECT table_schema, table_name
		FROM information_schema.tables
		WHERE table_type = 'BASE TABLE'
		  AND table_schema NOT IN ('pg_catalog', 'information_schema')
		ORDER BY table_schema, table_name
		LIMIT ?
		""";

	private static final String KEY_COLUMNS_SQL = """
		SELECT tc.table_schema, tc.table_name, kcu.column_name
		FROM information_schema.table_constraints tc
		JOIN information_schema.key_column_usage kcu
		  ON tc.constraint_name = kcu.constraint_name
		 AND tc.table_schema = kcu.table_schema
		 AND tc.table_name = kcu.table_name
		WHERE tc.constraint_type IN ('PRIMARY KEY', 'FOREIGN KEY')
		  AND tc.table_schema NOT IN ('pg_catalog', 'information_schema')
		ORDER BY tc.table_schema, tc.table_name, kcu.ordinal_position
		LIMIT ?
		""";

	private static final String INDEXES_SQL = """
		SELECT schemaname, tablename, indexname
		FROM pg_indexes
		WHERE schemaname NOT IN ('pg_catalog', 'information_schema')
		ORDER BY schemaname, tablename, indexname
		LIMIT ?
		""";

	private static final String NUMERIC_COLUMNS_SQL = """
		SELECT table_schema, table_name, column_name
		FROM information_schema.columns
		WHERE table_schema NOT IN ('pg_catalog', 'information_schema')
		  AND data_type IN (
		      'smallint',
		      'integer',
		      'bigint',
		      'numeric',
		      'decimal',
		      'real',
		      'double precision'
		  )
		ORDER BY table_schema, table_name, ordinal_position
		""";

	private static final String ALL_COLUMNS_SQL = """
		SELECT table_schema, table_name, column_name
		FROM information_schema.columns
		WHERE table_schema NOT IN ('pg_catalog', 'information_schema')
		ORDER BY table_schema, table_name, ordinal_position
		""";

	private final ObjectMapper objectMapper;

	public PostgresJdbcClient(ObjectMapper objectMapper) {
		this.objectMapper = objectMapper;
	}

	/**
	 * Проверяет, что соединение с базой может быть открыто
	 */
	public void testConnection(ConnectionDetails connectionDetails) {
		try (Connection ignored = openConnection(connectionDetails)) {
			// Для проверки подключения достаточно успешно открыть и закрыть соединение
		} catch (SQLException exception) {
			if (isConnectionError(exception)) {
				throw new ServiceUnavailableException("Cannot connect to PostgreSQL.");
			}
			throw new ServiceUnavailableException("Cannot connect to PostgreSQL: " + sanitizeSqlMessage(exception.getMessage()));
		}
	}

	/**
	 * Считывает краткий снимок схемы PostgreSQL
	 */
	public SchemaSnapshot readSchema(ConnectionDetails connectionDetails) {
		try (Connection connection = openConnection(connectionDetails)) {
			List<TableRef> tables = loadTables(connection);
			List<String> keyColumns = loadKeyColumns(connection);
			List<String> indexes = loadIndexes(connection);
			Map<String, List<String>> numericColumns = loadNumericColumns(connection);
			Map<String, List<String>> allColumns = loadAllColumns(connection);

			SchemaSummary summary = new SchemaSummary(
				!tables.isEmpty(),
				tables.stream().map(TableRef::qualifiedName).toList(),
				keyColumns,
				indexes,
				"postgresql"
			);

			return new SchemaSnapshot(summary, tables, numericColumns, allColumns);
		} catch (SQLException exception) {
			if (isConnectionError(exception)) {
				throw new ServiceUnavailableException("Cannot connect to PostgreSQL.");
			}
			throw new ServiceUnavailableException("Cannot read PostgreSQL schema: " + sanitizeSqlMessage(exception.getMessage()));
		}
	}

	/**
	 * Выполняет read-only запрос и ограничивает размер возвращаемого набора строк
	 */
	public QueryResultData executeReadOnlyQuery(
		ConnectionDetails connectionDetails,
		String sql,
		int rowLimit
	) {
		String boundedSql = "SELECT * FROM (" + sql + ") AS sql_assistant_result LIMIT ?";
		try (
			Connection connection = openConnection(connectionDetails);
			PreparedStatement statement = connection.prepareStatement(boundedSql)
		) {
			statement.setInt(1, rowLimit);
			try (ResultSet resultSet = statement.executeQuery()) {
				return toQueryResultData(resultSet);
			}
		} catch (SQLException exception) {
			if (isConnectionError(exception)) {
				throw new ServiceUnavailableException("Cannot execute query. PostgreSQL connection is unavailable.");
			}
			throw new UnprocessableEntityException("PostgreSQL rejected SQL query: " + sanitizeSqlMessage(exception.getMessage()));
		}
	}

	/**
	 * Строит JSON-представление EXPLAIN-плана для SQL-запроса
	 */
	public Map<String, Object> explainQuery(ConnectionDetails connectionDetails, String sql) {
		String explainSql = "EXPLAIN (FORMAT JSON) " + sql;
		try (
			Connection connection = openConnection(connectionDetails);
			Statement statement = connection.createStatement();
			ResultSet resultSet = statement.executeQuery(explainSql)
		) {
			if (!resultSet.next()) {
				throw new UnprocessableEntityException("PostgreSQL returned an empty EXPLAIN payload.");
			}

			Object explainRaw = resultSet.getObject(1);
			if (explainRaw == null) {
				throw new UnprocessableEntityException("PostgreSQL returned NULL for EXPLAIN payload.");
			}

			// PostgreSQL возвращает JSON-план либо как массив из одного объекта, либо как объект
			JsonNode explainNode = objectMapper.readTree(explainRaw.toString());
			if (explainNode.isArray() && !explainNode.isEmpty()) {
				return objectMapper.convertValue(explainNode.get(0), new TypeReference<>() {
				});
			}
			if (explainNode.isObject()) {
				return objectMapper.convertValue(explainNode, new TypeReference<>() {
				});
			}

			throw new UnprocessableEntityException("PostgreSQL returned EXPLAIN in an unsupported format.");
		} catch (SQLException exception) {
			if (isConnectionError(exception)) {
				throw new ServiceUnavailableException("Cannot build EXPLAIN plan. PostgreSQL connection is unavailable.");
			}
			throw new UnprocessableEntityException("PostgreSQL cannot build EXPLAIN plan: " + sanitizeSqlMessage(exception.getMessage()));
		} catch (UnprocessableEntityException exception) {
			throw exception;
		} catch (Exception exception) {
			throw new ServiceUnavailableException("Cannot parse EXPLAIN JSON payload.", exception);
		}
	}

	/**
	 * Открывает read-only JDBC-соединение по параметрам пользователя
	 */
	private Connection openConnection(ConnectionDetails connectionDetails) throws SQLException {
		validateConnectionDetails(connectionDetails);
		String encodedDatabase = URLEncoder.encode(connectionDetails.database().trim(), StandardCharsets.UTF_8);
		String jdbcUrl = "jdbc:postgresql://%s:%d/%s?connectTimeout=5&socketTimeout=20"
			.formatted(connectionDetails.host().trim(), connectionDetails.port(), encodedDatabase);

		Connection connection = DriverManager.getConnection(
			jdbcUrl,
			connectionDetails.username(),
			connectionDetails.password()
		);
		connection.setReadOnly(true);
		return connection;
	}

	/**
	 * Проверяет корректность частей строки подключения
	 */
	private void validateConnectionDetails(ConnectionDetails connectionDetails) {
		if (hasInvalidConnectionPart(connectionDetails.host())) {
			throw new IllegalArgumentException("Connection host contains unsupported characters.");
		}
		if (hasInvalidConnectionPart(connectionDetails.database())) {
			throw new IllegalArgumentException("Connection database contains unsupported characters.");
		}
	}

	/**
	 * Определяет наличие недопустимых символов в части подключения
	 */
	private boolean hasInvalidConnectionPart(String value) {
		return value.chars().anyMatch(ch -> Character.isWhitespace(ch) || ch == '/' || ch == '\\' || ch == '?' || ch == '#');
	}

	/**
	 * Загружает список пользовательских таблиц
	 */
	private List<TableRef> loadTables(Connection connection) throws SQLException {
		try (PreparedStatement statement = connection.prepareStatement(TABLES_SQL)) {
			statement.setInt(1, SCHEMA_ITEM_LIMIT);
			try (ResultSet resultSet = statement.executeQuery()) {
				List<TableRef> tables = new ArrayList<>();
				while (resultSet.next()) {
					tables.add(new TableRef(resultSet.getString(1), resultSet.getString(2)));
				}
				return tables;
			}
		}
	}

	/**
	 * Загружает список первичных и внешних ключей
	 */
	private List<String> loadKeyColumns(Connection connection) throws SQLException {
		try (PreparedStatement statement = connection.prepareStatement(KEY_COLUMNS_SQL)) {
			statement.setInt(1, SCHEMA_ITEM_LIMIT);
			try (ResultSet resultSet = statement.executeQuery()) {
				List<String> keyColumns = new ArrayList<>();
				while (resultSet.next()) {
					keyColumns.add("%s.%s.%s".formatted(
						resultSet.getString(1),
						resultSet.getString(2),
						resultSet.getString(3)
					));
				}
				return keyColumns;
			}
		}
	}

	/**
	 * Загружает список индексов
	 */
	private List<String> loadIndexes(Connection connection) throws SQLException {
		try (PreparedStatement statement = connection.prepareStatement(INDEXES_SQL)) {
			statement.setInt(1, SCHEMA_ITEM_LIMIT);
			try (ResultSet resultSet = statement.executeQuery()) {
				List<String> indexes = new ArrayList<>();
				while (resultSet.next()) {
					indexes.add("%s.%s:%s".formatted(
						resultSet.getString(1),
						resultSet.getString(2),
						resultSet.getString(3)
					));
				}
				return indexes;
			}
		}
	}

	/**
	 * Загружает числовые колонки по таблицам
	 */
	private Map<String, List<String>> loadNumericColumns(Connection connection) throws SQLException {
		try (PreparedStatement statement = connection.prepareStatement(NUMERIC_COLUMNS_SQL)) {
			try (ResultSet resultSet = statement.executeQuery()) {
				Map<String, List<String>> numericColumns = new LinkedHashMap<>();
				while (resultSet.next()) {
					String qualifiedTable = "%s.%s".formatted(resultSet.getString(1), resultSet.getString(2));
					numericColumns.computeIfAbsent(qualifiedTable, ignored -> new ArrayList<>())
						.add(resultSet.getString(3));
				}
				return numericColumns;
			}
		}
	}

	/**
	 * Загружает все колонки по таблицам
	 */
	private Map<String, List<String>> loadAllColumns(Connection connection) throws SQLException {
		try (PreparedStatement statement = connection.prepareStatement(ALL_COLUMNS_SQL)) {
			try (ResultSet resultSet = statement.executeQuery()) {
				Map<String, List<String>> allColumns = new LinkedHashMap<>();
				while (resultSet.next()) {
					String qualifiedTable = "%s.%s".formatted(resultSet.getString(1), resultSet.getString(2));
					allColumns.computeIfAbsent(qualifiedTable, ignored -> new ArrayList<>())
						.add(resultSet.getString(3));
				}
				return allColumns;
			}
		}
	}

	/**
	 * Преобразует ResultSet в сериализуемую структуру ответа
	 */
	private QueryResultData toQueryResultData(ResultSet resultSet) throws SQLException {
		ResultSetMetaData metaData = resultSet.getMetaData();
		List<String> columns = new ArrayList<>();
		for (int index = 1; index <= metaData.getColumnCount(); index++) {
			columns.add(metaData.getColumnLabel(index));
		}

		List<List<Object>> rows = new ArrayList<>();
		while (resultSet.next()) {
			List<Object> row = new ArrayList<>(metaData.getColumnCount());
			for (int index = 1; index <= metaData.getColumnCount(); index++) {
				row.add(normalizeJdbcValue(resultSet.getObject(index)));
			}
			rows.add(row);
		}

		return new QueryResultData(columns, rows, rows.size());
	}

	/**
	 * Нормализует JDBC-значения для безопасной сериализации в JSON
	 */
	private Object normalizeJdbcValue(Object value) throws SQLException {
		if (value == null) {
			return null;
		}
		if (value instanceof Number || value instanceof Boolean || value instanceof String) {
			return value;
		}
		if (value instanceof Temporal) {
			return value.toString();
		}
		if (value instanceof byte[] bytes) {
			return Base64.getEncoder().encodeToString(bytes);
		}
		if (value instanceof Array sqlArray) {
			Object rawArray = sqlArray.getArray();
			sqlArray.free();
			return rawArray;
		}
		return value.toString();
	}

	/**
	 * Определяет ошибки обрыва или недоступности соединения
	 */
	private boolean isConnectionError(SQLException exception) {
		return exception.getSQLState() != null && exception.getSQLState().startsWith("08");
	}

	/**
	 * Очищает текст SQL-ошибки от переводов строк и табуляции
	 */
	private String sanitizeSqlMessage(String rawMessage) {
		if (rawMessage == null || rawMessage.isBlank()) {
			return "Unknown PostgreSQL error.";
		}
		return rawMessage.replaceAll("[\\r\\n\\t]+", " ").strip();
	}

	/**
	 * Описывает таблицу PostgreSQL вместе со схемой
	 */
	public record TableRef(String schema, String table) {

		/**
		 * Возвращает полное имя таблицы в формате schema.table
		 */
		public String qualifiedName() {
			return schema + "." + table;
		}
	}

	/**
	 * Хранит снимок схемы и вспомогательные списки колонок
	 */
	public record SchemaSnapshot(
		SchemaSummary summary,
		List<TableRef> tables,
		Map<String, List<String>> numericColumnsByTable,
		Map<String, List<String>> columnsByTable
	) {
	}
}
