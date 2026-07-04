package ru.polytex.sqlassistant.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

/**
 * Хранит параметры подключения к PostgreSQL
 */
public record ConnectionDetails(
	@NotBlank String host,
	@NotNull @Min(1) @Max(65535) Integer port,
	@NotBlank String database,
	@NotBlank String username,
	@NotBlank String password
) {
}
