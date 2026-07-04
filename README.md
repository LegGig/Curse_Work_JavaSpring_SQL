[![Review Assignment Due Date](https://classroom.github.com/assets/deadline-readme-button-22041afd0340ce965d47ae6ef1cefeee28c7c493a6346c4f15d667ab976d596c.svg)](https://classroom.github.com/a/LcOqXkU0)
# Курсовой проект
Требования к курсовому проекту и отчету изложены в https://docs.google.com/document/d/1k42nVQkDEaMl5kefqHmu8NT_SnhT8eyDCu5Ss3GQL60
- проект проверяется автоматически в classroom
- должны проходить тесты и валидация jacoco при запуске `./gradlew test` (валидация покрытия кода тестами уже настроена в `build.gradle`) 

## Техническое описание сервиса
**Дисциплина:** Технологии разработки качественного программного обеспечения  
**Группа:** В5130904/30321  
**Учебный год:** 2025/2026

**Выполнили:** А.А. Прокофьев, В.В. Киров  
**Руководитель:** Н.Г. Смирнов

---

## 1. Введение

`SQL Assistant` - учебный веб-сервис на Java/Spring Boot для работы с локальной PostgreSQL-базой в read-only режиме. Приложение принимает подключение к БД от пользователя, извлекает схему и помогает либо сформировать SQL по вопросу на естественном языке, либо проанализировать уже готовый SQL-запрос.

Сценарий анализа строится как последовательность «вопрос -> SQL -> проверка безопасности -> выполнение -> объяснение результата». Генерация SQL и объяснений может выполняться через локальную Ollama-модель, а при недоступности модели сервис продолжает работу через детерминированный fallback.

Сценарий оптимизации строится как последовательность «SQL -> EXPLAIN (FORMAT JSON) -> разбор плана -> рекомендации». В этом режиме сервис показывает технические findings, предупреждения и предложения по индексам, а при доступной LLM дополнительно формирует модельное резюме оптимизации.

---

## 2. Архитектура

### 2.1 Общая схема

![Архитектурная схема](pics/arc_diagram.png)

Клиентская часть реализована как SPA на статических файлах и обращается к REST API. Контроллер принимает запросы и передает их в сервисный слой, где выполняются валидация, работа с PostgreSQL и, при необходимости, вызов Ollama. Состояние пользовательской сессии хранится на клиенте в `sessionStorage`, сервер работает stateless.

### 2.2 Ключевые компоненты

![Диаграмма классов](pics/class_diagram.png)

Входной класс `SqlAssistantApplication` запускает Spring Boot без автонастроенного DataSource, потому что параметры подключения к БД приходят в каждом пользовательском запросе. Контроллер `SqlController` предоставляет три endpoint-а: `/sql/connect`, `/sql/analyze` и `/sql/optimize`.

Класс `PostgresJdbcClient` отвечает за JDBC-взаимодействие: проверку соединения, чтение схемы, выполнение read-only SQL и построение EXPLAIN-плана. Класс `SqlSafetyValidator` обеспечивает ограничения безопасности, разрешая только одиночные `SELECT/WITH` запросы без комментариев, опасных ключевых слов и потенциально небезопасных функций PostgreSQL.

Бизнес-логика разделена на два сервиса: `JdbcSqlAnalysisService` для сценария анализа вопроса и `JdbcSqlOptimizationService` для сценария оптимизации SQL. Deterministic-разбор плана вынесен в `ExplainPlanAnalyzer`, а интеграция с локальной моделью реализована в `OllamaChatClient`. Единый формат ошибок API формирует `ApiExceptionHandler`.

### 2.3 Последовательность выполнения анализа

![Диаграмма последовательности](pics/sq_diagram.png)

---

## 3. Клиентская часть и API

### 3.1 SPA-интерфейс

Интерфейс состоит из двух экранов. На `index.html` пользователь заполняет параметры подключения к PostgreSQL и выполняет проверку соединения. После успешного подключения открывается `workspace.html`, где доступны формы анализа вопроса и оптимизации SQL, а также форматированный вывод результата в двух представлениях: обзорном и полном JSON.

Клиент сохраняет параметры подключения в `sessionStorage` под ключом `sqlAssistant.connection`, а краткую сводку схемы под ключом `sqlAssistant.schemaSummary`. В рабочей форме предусмотрено ограничение `row_limit` в диапазоне `0..100`.

### 3.2 REST API

Сервис использует JSON и `snake_case` для полей. Endpoint `POST /sql/connect` принимает объект подключения с полями `host`, `port`, `database`, `username`, `password`, проверяет доступность PostgreSQL и возвращает флаг `connected`, сообщение и `schema_summary`.

Endpoint `POST /sql/analyze` принимает объект `connection`, строку `question`, а также опциональные `include_plan` и `row_limit`. В ответе возвращаются `generated_sql`, `query_result` (колонки, строки и количество), `result_explanation`, опциональный `plan_json`, список `warnings` и актуальный `schema_summary`.

Endpoint `POST /sql/optimize` принимает объект `connection`, строку `sql` и опциональный флаг `include_index_advice`. В ответе сервис отдает исходный и оптимизированный SQL, EXPLAIN JSON, список findings, итоговые summary-поля, флаг `llm_assisted`, рекомендации по индексам, предупреждения и `schema_summary`.

### 3.3 Формат ошибок

Ошибки возвращаются в едином формате:

```json
{
  "timestamp": "2026-04-14T12:00:00Z",
  "status": 422,
  "error": "Unprocessable Entity",
  "message": "PostgreSQL rejected SQL query: ...",
  "path": "/sql/analyze"
}
```

Практически значимые коды для API: `400` (ошибка валидации входных данных), `403` (нарушение SQL-безопасности), `422` (запрос не удалось корректно обработать), `503` (внешний сервис недоступен).

---

## 4. Демонстрация работоспособности

Для локального запуска нужны Java 17 и PostgreSQL; Ollama используется опционально. Приложение запускается через Gradle:

```bash
# Windows
gradlew.bat bootRun

# Linux/macOS
./gradlew bootRun
```

После старта сервис доступен по адресу `http://localhost:8080`.

Пример проверки подключения:

```bash
curl -X POST http://localhost:8080/sql/connect \
  -H "Content-Type: application/json" \
  -d "{\"host\":\"localhost\",\"port\":5432,\"database\":\"postgres\",\"username\":\"postgres\",\"password\":\"postgres\"}"
```

Пример анализа вопроса:

```bash
curl -X POST http://localhost:8080/sql/analyze \
  -H "Content-Type: application/json" \
  -d "{\"connection\":{\"host\":\"localhost\",\"port\":5432,\"database\":\"postgres\",\"username\":\"postgres\",\"password\":\"postgres\"},\"question\":\"Show employees count\",\"include_plan\":true,\"row_limit\":20}"
```

Пример оптимизации SQL:

```bash
curl -X POST http://localhost:8080/sql/optimize \
  -H "Content-Type: application/json" \
  -d "{\"connection\":{\"host\":\"localhost\",\"port\":5432,\"database\":\"postgres\",\"username\":\"postgres\",\"password\":\"postgres\"},\"sql\":\"SELECT * FROM employees ORDER BY created_at\",\"include_index_advice\":true}"
```

При корректной работе `/sql/connect` возвращает успешный статус и схему, `/sql/analyze` возвращает исполняемый SQL и интерпретацию результата, `/sql/optimize` возвращает вывод по плану выполнения и рекомендации по улучшению запроса. При недоступности PostgreSQL или Ollama сервис возвращает контролируемые ошибки, а в режиме необязательной LLM продолжает работу через fallback.

---

## 5. Оценка достижения цели

Цель проекта достигнута: реализован работающий SQL-assistant с безопасным read-only контуром, анализом пользовательских запросов и модулем оптимизации SQL на основе EXPLAIN-планов.

### Распределение работ

| Участник | Выполненные работы |
|----------|---------------------|
| Прокофьев А.А. | Базовая архитектура бэкенда; интеграция с Ollama, генерация/анализ SQL, валидация read-only SQL; DTO для оптимизации|
| Киров В.В. | Разработка клиентской части; контролер, подключение к PostgreSQL, DTO схемы, обрабтка ошибок и API-обвязки; тесты; подготовка документации. |

### Количественные характеристики

| Характеристика              | Значение |
|-----------------------------|----------|
| Классов / записей (backend) | 27       |
| Эндпоинтов REST API         | 3        |
| Строк кода (backend)        | 2119     |
| Файлов SPA (HTML/JS/CSS)    | 5        |
| Строк кода (frontend)       | 1994     |

### Технологии

- Java 21, Spring Boot 3.3.5, Spring AI
- Ollama (локальная LLM)
- HTML + JavaScript (SPA) + CSS
- PostgreSQL JDBC Driver

### Паттерны проектирования

- **MVC** — контролер отделенный от сервисов и DTO `SqlController`.
- **Strategy** — работа через интерфейс сервисов с реализациями.
- **Facade** — упрощенная обёртка над сложными подсистемами `PostgresJDBCClient` `OllamaChatClient`.
- **Adapter** — преобразование внешних форматов в внутренние структуры.
- **Dependency Injection (IOC)** — констркутурная инъекция зависимости
- **DTO** — разделение доменных моделей и объектов десериализации ответов ИИ.
- **Template Method** — Переопределение этапа конфигурации MVC.
