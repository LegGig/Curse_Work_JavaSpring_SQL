package ru.polytex.sqlassistant.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Настраивает раздачу статических ресурсов приложения
 */
@Configuration
public class WebResourceConfig implements WebMvcConfigurer {

	/**
	 * Регистрирует обработчик ресурсов для каталога mascot
	 */
	@Override
	public void addResourceHandlers(ResourceHandlerRegistry registry) {
		registry.addResourceHandler("/mascot/**")
			.addResourceLocations("classpath:/mascot/");
	}
}
