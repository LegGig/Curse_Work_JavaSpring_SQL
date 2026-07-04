package ru.polytex.sqlassistant.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

/**
 * Описывает тело запроса на анализ SQL
 */
public record AnalyzeSqlRequest(
	@NotNull @Valid ConnectionDetails connection,
	@NotBlank String question,
	Boolean includePlan,
	@Min(0) @Max(100) Integer rowLimit
) {

	/**
	 * Возвращает признак необходимости строить план выполнения
	 */
	public boolean isPlanIncluded() {
		return includePlan == null || includePlan;
	}
}
