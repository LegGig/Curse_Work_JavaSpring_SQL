package ru.polytex.sqlassistant.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

/**
 * Описывает тело запроса на оптимизацию SQL
 */
public record OptimizeSqlRequest(
	@NotNull @Valid ConnectionDetails connection,
	@NotBlank String sql,
	Boolean includeIndexAdvice
) {

	/**
	 * Возвращает признак необходимости строить рекомендации по индексам
	 */
	public boolean isIndexAdviceIncluded() {
		return includeIndexAdvice == null || includeIndexAdvice;
	}
}
