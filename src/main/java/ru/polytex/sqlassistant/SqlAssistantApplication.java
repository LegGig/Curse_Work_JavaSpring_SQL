package ru.polytex.sqlassistant;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration;

/**
 * Точка входа Spring Boot приложения SQL Assistant
 */
@SpringBootApplication(exclude = DataSourceAutoConfiguration.class)
public class SqlAssistantApplication {

	/**
	 * Запускает приложение
	 */
	public static void main(String[] args) {
		SpringApplication.run(SqlAssistantApplication.class, args);
	}

}
