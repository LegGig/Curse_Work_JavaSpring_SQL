package ru.polytex.sqlassistant.service;

import ru.polytex.sqlassistant.dto.AnalyzeSqlRequest;
import ru.polytex.sqlassistant.dto.AnalyzeSqlResponse;

/**
 * Описывает сервис анализа вопроса и генерации SQL
 */
public interface SqlAnalysisService {

	/**
	 * Анализирует пользовательский вопрос и возвращает результат выполнения SQL
	 */
	AnalyzeSqlResponse analyze(AnalyzeSqlRequest request);
}
