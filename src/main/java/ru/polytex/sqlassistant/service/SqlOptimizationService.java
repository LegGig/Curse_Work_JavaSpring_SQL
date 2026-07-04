package ru.polytex.sqlassistant.service;

import ru.polytex.sqlassistant.dto.OptimizeSqlRequest;
import ru.polytex.sqlassistant.dto.OptimizeSqlResponse;

/**
 * Описывает сервис оптимизации SQL-запроса
 */
public interface SqlOptimizationService {

	/**
	 * Анализирует и оптимизирует переданный SQL-запрос
	 */
	OptimizeSqlResponse optimize(OptimizeSqlRequest request);
}
