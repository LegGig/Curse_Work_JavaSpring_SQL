// Ссылки на основные элементы рабочей страницы
const analyzeForm = document.getElementById("analyze-form");
const optimizeForm = document.getElementById("optimize-form");
const analyzeFriendlyOutput = document.getElementById("analyze-friendly-output");
const analyzeJsonOutput = document.getElementById("analyze-json-output");
const optimizeFriendlyOutput = document.getElementById("optimize-friendly-output");
const optimizeJsonOutput = document.getElementById("optimize-json-output");
const workspaceSchemaOutput = document.getElementById("workspace-schema-output");
const rowLimitInput = document.getElementById("row-limit");
const disconnectButton = document.getElementById("disconnect-button");
const connectionBadge = document.getElementById("connection-badge");
const connectionStatus = document.getElementById("connection-status");
const connectionStatusText = document.getElementById("connection-status-text");
const statusMascot = document.getElementById("status-mascot");

const STORAGE_KEY = "sqlAssistant.connection";
const SCHEMA_STORAGE_KEY = "sqlAssistant.schemaSummary";
const STATUS_AUTO_HIDE_MS = 6000;
const MIN_ROW_LIMIT = 0;
const MAX_ROW_LIMIT = 100;

let connectionStatusHideTimer = null;
const defaultMascotSrc = statusMascot?.getAttribute("src") ?? null;

// Возвращает изображение mascotа для выбранного состояния
function mascotSourceForTone(tone) {
    if (!statusMascot) {
        return null;
    }
    if (tone === "error") {
        return statusMascot.dataset.errorSrc || defaultMascotSrc;
    }
    if (tone === "success") {
        return statusMascot.dataset.successSrc || defaultMascotSrc;
    }
    return defaultMascotSrc;
}

// Обновляет изображение mascotа в панели статуса
function setMascotForTone(tone) {
    if (!statusMascot) {
        connectionStatus.classList.add("no-mascot");
        return;
    }

    const nextSource = mascotSourceForTone(tone);
    if (!nextSource) {
        connectionStatus.classList.add("no-mascot");
        return;
    }

    if (statusMascot.getAttribute("src") !== nextSource) {
        statusMascot.setAttribute("src", nextSource);
    }
}

// Подписывает mascotа на события загрузки и ошибки
function initStatusMascot() {
    if (!statusMascot) {
        connectionStatus.classList.add("no-mascot");
        return;
    }

    statusMascot.addEventListener("load", () => {
        connectionStatus.classList.remove("no-mascot");
    });

    statusMascot.addEventListener("error", () => {
        connectionStatus.classList.add("no-mascot");
    });
}

// Загружает параметры подключения из sessionStorage
function loadConnection() {
    const rawConnection = sessionStorage.getItem(STORAGE_KEY);
    if (!rawConnection) {
        return null;
    }

    try {
        const connection = JSON.parse(rawConnection);
        if (!connection || typeof connection !== "object") {
            return null;
        }

        const requiredKeys = ["host", "port", "database", "username", "password"];
        const hasAllKeys = requiredKeys.every((key) => Object.hasOwn(connection, key));
        if (!hasAllKeys) {
            return null;
        }

        return {
            host: String(connection.host).trim(),
            port: Number(connection.port),
            database: String(connection.database).trim(),
            username: String(connection.username).trim(),
            password: String(connection.password)
        };
    } catch {
        return null;
    }
}

// Загружает сводку по схеме из sessionStorage
function loadSchemaSummary() {
    const rawSchemaSummary = sessionStorage.getItem(SCHEMA_STORAGE_KEY);
    if (!rawSchemaSummary) {
        return null;
    }

    try {
        const schemaSummary = JSON.parse(rawSchemaSummary);
        if (!schemaSummary || typeof schemaSummary !== "object") {
            return null;
        }
        return schemaSummary;
    } catch {
        sessionStorage.removeItem(SCHEMA_STORAGE_KEY);
        return null;
    }
}

// Сохраняет сводку по схеме в sessionStorage
function saveSchemaSummary(summary) {
    if (!summary || typeof summary !== "object") {
        sessionStorage.removeItem(SCHEMA_STORAGE_KEY);
        return;
    }
    sessionStorage.setItem(SCHEMA_STORAGE_KEY, JSON.stringify(summary));
}

// Блокирует или разблокирует все кнопки на рабочей странице
function setPageButtonsDisabled(disabled) {
    const buttons = document.querySelectorAll("button");
    buttons.forEach((button) => {
        button.disabled = disabled;
    });
}

// Нормализует значение лимита строк в допустимый диапазон интерфейса
function normalizeRowLimitInput() {
    if (!rowLimitInput) {
        return null;
    }

    const rawValue = rowLimitInput.value.trim();
    if (rawValue === "") {
        return null;
    }

    const numericValue = Number(rawValue);
    if (!Number.isFinite(numericValue)) {
        rowLimitInput.value = String(MAX_ROW_LIMIT);
        return MAX_ROW_LIMIT;
    }

    const normalizedValue = Math.min(MAX_ROW_LIMIT, Math.max(MIN_ROW_LIMIT, Math.trunc(numericValue)));
    rowLimitInput.value = String(normalizedValue);
    return normalizedValue;
}

// Сбрасывает таймер автоскрытия панели статуса
function clearConnectionStatusHideTimer() {
    if (connectionStatusHideTimer !== null) {
        clearTimeout(connectionStatusHideTimer);
        connectionStatusHideTimer = null;
    }
}

// Запускает автоскрытие панели статуса
function scheduleConnectionStatusHide(timeoutMs = STATUS_AUTO_HIDE_MS) {
    clearConnectionStatusHideTimer();
    connectionStatusHideTimer = setTimeout(() => {
        connectionStatus.classList.add("hidden");
    }, timeoutMs);
}

// Обновляет текст, стиль и время показа панели статуса
function setConnectionStatus(message, tone = "neutral", autoHideMs = STATUS_AUTO_HIDE_MS) {
    if (connectionStatusText) {
        connectionStatusText.textContent = message;
    }
    connectionStatus.classList.remove("neutral", "success", "error");
    connectionStatus.classList.add(tone);
    setMascotForTone(tone);
    connectionStatus.classList.remove("hidden");

    if (autoHideMs > 0) {
        scheduleConnectionStatusHide(autoHideMs);
    } else {
        clearConnectionStatusHideTimer();
    }
}

// Возвращает пользователя на страницу подключения
function redirectToConnectPage() {
    window.location.replace("/");
}

// Экранирует текст перед вставкой в HTML
function escapeHtml(value) {
    return String(value)
        .replaceAll("&", "&amp;")
        .replaceAll("<", "&lt;")
        .replaceAll(">", "&gt;")
        .replaceAll('"', "&quot;")
        .replaceAll("'", "&#39;");
}

// Форматирует объект в читаемый JSON
function prettyJson(value) {
    if (typeof value === "string") {
        return value;
    }
    try {
        return JSON.stringify(value, null, 2);
    } catch {
        return String(value);
    }
}

// Преобразует скалярное значение в HTML-представление
function formatScalar(value) {
    if (value === null || value === undefined) {
        return '<span class="result-null">null</span>';
    }
    if (Array.isArray(value) || typeof value === "object") {
        return escapeHtml(JSON.stringify(value));
    }
    return escapeHtml(String(value));
}

// Убирает из имени объекта стандартный префикс схемы public
function formatSchemaName(value) {
    if (value === null || value === undefined) {
        return '<span class="result-null">null</span>';
    }

    return escapeHtml(String(value).replace(/^public\./, ""));
}

// Строит сетку из пар ключ-значение
function buildKeyValueGrid(items) {
    const rows = items
        .filter((item) => item.value !== null && item.value !== undefined && item.value !== "")
        .map((item) => `
            <div class="result-kv">
                <span class="result-kv-label">${escapeHtml(item.label)}</span>
                <span class="result-kv-value">${formatScalar(item.value)}</span>
            </div>
        `)
        .join("");

    if (!rows) {
        return '<div class="result-empty">No structured details available.</div>';
    }

    return `<div class="result-grid">${rows}</div>`;
}

// Строит маркированный список значений
function buildList(items, emptyMessage, formatter = formatScalar) {
    if (!Array.isArray(items) || items.length === 0) {
        return `<div class="result-empty">${escapeHtml(emptyMessage)}</div>`;
    }

    return `
        <ul class="result-list">
            ${items.map((item) => `<li>${formatter(item)}</li>`).join("")}
        </ul>
    `;
}

// Формирует секцию результата с заголовком
function buildSection(title, content) {
    return `
        <section class="result-section is-collapsible is-expanded">
            <div class="result-section-head">
                <h3>${escapeHtml(title)}</h3>
                <button
                    type="button"
                    class="section-toggle"
                    data-section-toggle
                    aria-expanded="true"
                    title="Collapse section"
                >
                    <span class="section-toggle-icon" aria-hidden="true"></span>
                </button>
            </div>
            <div class="result-section-body">
                ${content}
            </div>
        </section>
    `;
}

// Формирует блок с SQL или другим кодом
function buildCodeBlock(title, code, emptyMessage) {
    const content = code && String(code).trim()
        ? `<pre class="result-code">${escapeHtml(String(code))}</pre>`
        : `<div class="result-empty">${escapeHtml(emptyMessage)}</div>`;
    return buildSection(title, content);
}

// Формирует текстовый блок результата
function buildTextBlock(title, text, emptyMessage) {
    const content = text && String(text).trim()
        ? `<div class="result-text">${escapeHtml(String(text))}</div>`
        : `<div class="result-empty">${escapeHtml(emptyMessage)}</div>`;
    return buildSection(title, content);
}

// Формирует блок статуса участия модели Ollama в оптимизации
function buildLlmStatus(llmAssisted) {
    const message = llmAssisted
        ? "Ollama contributed model-based optimization conclusions for this request."
        : "Ollama conclusions were not used for this request. Showing deterministic backend analysis only.";

    const toneClass = llmAssisted ? "success" : "";
    return `
        <section class="result-section">
            <h3>Model assistance</h3>
            <div class="result-summary-banner ${toneClass}">${escapeHtml(message)}</div>
        </section>
    `;
}

// Формирует табличное представление результата запроса
function buildTable(result) {
    const columns = Array.isArray(result?.columns) ? result.columns : [];
    const rows = Array.isArray(result?.rows) ? result.rows : [];

    if (columns.length === 0) {
        return buildSection("Query result", '<div class="result-empty">No result columns returned.</div>');
    }

    const header = columns.map((column) => `<th>${escapeHtml(column)}</th>`).join("");
    const body = rows.length > 0
        ? rows.map((row) => `
            <tr>
                ${columns.map((_, index) => `<td>${formatScalar(row?.[index])}</td>`).join("")}
            </tr>
        `).join("")
        : `<tr><td colspan="${columns.length}">No rows returned.</td></tr>`;

    const meta = buildKeyValueGrid([
        { label: "Columns", value: columns.length },
        { label: "Rows returned", value: result?.row_count ?? rows.length }
    ]);

    return buildSection("Query result", `
        ${meta}
        <div class="result-table-wrap">
            <table class="result-table">
                <thead>
                    <tr>${header}</tr>
                </thead>
                <tbody>${body}</tbody>
            </table>
        </div>
    `);
}

// Формирует блок краткой информации по извлеченной схеме
function buildSchemaSummaryContent(summary) {
    if (!summary || typeof summary !== "object") {
        return '<div class="result-empty">No schema summary returned.</div>';
    }

    return `
        ${buildKeyValueGrid([
            { label: "Source", value: summary.source },
            { label: "Schema extracted", value: summary.schema_extracted },
            { label: "Tables", value: Array.isArray(summary.tables) ? summary.tables.length : 0 },
            { label: "Key columns", value: Array.isArray(summary.key_columns) ? summary.key_columns.length : 0 },
            { label: "Indexes", value: Array.isArray(summary.indexes) ? summary.indexes.length : 0 }
        ])}
        <div class="result-columns">
            <div>
                <h4>Tables</h4>
                ${buildList(summary.tables, "No tables were returned.", formatSchemaName)}
            </div>
            <div>
                <h4>Key columns</h4>
                ${buildList(summary.key_columns, "No key columns were returned.", formatSchemaName)}
            </div>
            <div>
                <h4>Indexes</h4>
                ${buildList(summary.indexes, "No indexes were returned.", formatSchemaName)}
            </div>
        </div>
    `;
}

// Извлекает основные поля верхнего узла из JSON-плана
function summarizePlanJson(planJson) {
    const plan = planJson?.Plan;
    if (!plan || typeof plan !== "object") {
        return null;
    }

    return {
        nodeType: plan["Node Type"] ?? null,
        planRows: plan["Plan Rows"] ?? null,
        totalCost: plan["Total Cost"] ?? null,
        relationName: plan["Relation Name"] ?? null
    };
}

// Формирует блок краткой информации о плане выполнения
function buildPlanSummary(planJson) {
    const topNode = summarizePlanJson(planJson);
    const hasStructuredSummary = topNode && Object.values(topNode).some((value) => value !== null && value !== undefined && value !== "");

    if (!hasStructuredSummary) {
        return buildSection("Execution plan", '<div class="result-empty">Execution plan was not requested or not returned.</div>');
    }

    const topNodeBlock = hasStructuredSummary
        ? buildKeyValueGrid([
            { label: "Top node", value: topNode.nodeType },
            { label: "Estimated rows", value: topNode.planRows },
            { label: "Estimated total cost", value: topNode.totalCost },
            { label: "Relation", value: topNode.relationName }
        ])
        : "";

    return buildSection("Execution plan", topNodeBlock);
}

// Формирует блок предупреждений
function buildWarnings(title, warnings, emptyMessage) {
    return buildSection(title, buildList(warnings, emptyMessage));
}

// Формирует блок технических findings по SQL и EXPLAIN-плану
function buildPlanFindings(findings) {
    if (!Array.isArray(findings) || findings.length === 0) {
        return buildSection("Technical findings", '<div class="result-empty">No technical findings were returned.</div>');
    }

    const cards = findings.map((finding) => `
        <article class="result-item-card">
            ${buildKeyValueGrid([
                { label: "Code", value: finding.code },
                { label: "Severity", value: finding.severity },
                { label: "Relation", value: finding.relation_name },
                { label: "Expression", value: finding.expression }
            ])}
            ${finding.title ? `<h4>${escapeHtml(finding.title)}</h4>` : ""}
            ${finding.details ? `<div class="result-text">${escapeHtml(finding.details)}</div>` : ""}
        </article>
    `).join("");

    return buildSection("Technical findings", `<div class="result-card-list">${cards}</div>`);
}

// Формирует блок рекомендаций по индексам
function buildIndexRecommendations(recommendations) {
    if (!Array.isArray(recommendations) || recommendations.length === 0) {
        return buildSection("Index recommendations", '<div class="result-empty">No index recommendations were returned.</div>');
    }

    const cards = recommendations.map((recommendation) => `
        <article class="result-item-card">
            ${buildKeyValueGrid([
                { label: "Table", value: recommendation.table_name },
                { label: "Columns", value: Array.isArray(recommendation.columns) ? recommendation.columns.join(", ") : null }
            ])}
            ${recommendation.reason ? `<div class="result-text">${escapeHtml(recommendation.reason)}</div>` : ""}
            ${recommendation.ddl_suggestion ? `<pre class="result-code">${escapeHtml(recommendation.ddl_suggestion)}</pre>` : ""}
        </article>
    `).join("");

    return buildSection("Index recommendations", `<div class="result-card-list">${cards}</div>`);
}

// Отрисовывает превью результата анализа
function renderAnalyzeOverview(payload) {
    return `
        <div class="result-summary-banner success">
            Analysis completed successfully.
        </div>
        ${buildCodeBlock("Generated SQL", payload.generated_sql, "No SQL was returned.")}
        ${buildTextBlock("Result explanation", payload.result_explanation, "No explanation was returned.")}
        ${buildTable(payload.query_result)}
        ${buildPlanSummary(payload.plan_json)}
        ${buildWarnings("Warnings", payload.warnings, "No warnings were returned.")}
    `;
}

// Отрисовывает превью результата оптимизации
function renderOptimizeOverview(payload) {
    return `
        <div class="result-summary-banner success">
            Optimization completed successfully.
        </div>
        ${buildLlmStatus(payload.llm_assisted)}
        ${buildTextBlock("Optimization verdict", payload.optimization_verdict, "No optimization verdict was returned.")}
        ${buildTextBlock("Optimization summary", payload.optimization_summary, "No optimization summary was returned.")}
        ${buildCodeBlock("Original SQL", payload.original_sql, "No original SQL was returned.")}
        ${buildCodeBlock("Optimized SQL", payload.optimized_sql, "No optimized SQL was returned.")}
        ${buildPlanSummary(payload.plan_json)}
        ${buildPlanFindings(payload.findings)}
        ${buildIndexRecommendations(payload.index_recommendations)}
        ${buildWarnings("Warnings", payload.warnings, "No warnings were returned.")}
    `;
}

// Обновляет отдельную блок-схемы в рабочей области
function renderWorkspaceSchemaSummary(summary) {
    saveSchemaSummary(summary);
    workspaceSchemaOutput.innerHTML = buildSchemaSummaryContent(summary);
}

// Отрисовывает описание ошибки
function renderErrorOverview(title, response, fallbackMessage) {
    const message = response?.message || fallbackMessage;
    const details = buildKeyValueGrid([
        { label: "HTTP status", value: response?.status },
        { label: "Error", value: response?.error },
        { label: "Path", value: response?.path }
    ]);

    return `
        <div class="result-summary-banner error">
            ${escapeHtml(title)}
        </div>
        <section class="result-section">
            <h3>Error details</h3>
            <div class="result-text">${escapeHtml(message)}</div>
            ${details}
        </section>
    `;
}

// Создает адаптер вывода для обзорной и JSON-вкладки
function createResultRenderer(config) {
    return {
        setLoading() {
            config.friendlyOutput.innerHTML = '<div class="result-empty">Running request...</div>';
            config.jsonOutput.value = "Running request...";
        },
        renderSuccess(payload) {
            config.friendlyOutput.innerHTML = config.overviewRenderer(payload);
            config.jsonOutput.value = prettyJson(payload);
        },
        renderError(payload, rawText, statusCode) {
            const response = payload && typeof payload === "object"
                ? payload
                : { status: statusCode, message: rawText };
            config.friendlyOutput.innerHTML = renderErrorOverview(
                config.errorTitle,
                response,
                config.fallbackErrorMessage
            );
            config.jsonOutput.value = payload ? prettyJson(payload) : rawText;
        }
    };
}

// Выполняет POST-запрос и обновляет обе вкладки результата
async function postJson(url, payload, renderer, options) {
    renderer.setLoading();
    setConnectionStatus(options.pendingMessage, "neutral", 0);
    setPageButtonsDisabled(true);

    try {
        const response = await fetch(url, {
            method: "POST",
            headers: { "Content-Type": "application/json" },
            body: JSON.stringify(payload)
        });

        const raw = await response.text();
        let parsed = null;
        try {
            parsed = JSON.parse(raw);
        } catch {
            parsed = null;
        }

        // При успешном ответе показываем обзорное и JSON-представление
        if (response.ok) {
            renderer.renderSuccess(parsed ?? { raw_response: raw });
            setConnectionStatus(options.successMessage, "success");
            return;
        }

        renderer.renderError(parsed, raw, response.status);
        setConnectionStatus(options.errorMessage, "error");
    } catch {
        renderer.renderError(null, "Request failed before a valid response was received.", null);
        setConnectionStatus(options.networkErrorMessage, "error");
    } finally {
        setPageButtonsDisabled(false);
    }
}

// Подключает переключение между вкладками результата
function setupResultTabs() {
    const resultShells = document.querySelectorAll("[data-result-shell]");

    resultShells.forEach((shell) => {
        const tabs = shell.querySelectorAll("[data-result-tab]");

        tabs.forEach((tab) => {
            tab.addEventListener("click", () => {
                const targetId = tab.dataset.resultTab;
                const panels = shell.querySelectorAll(".result-panel");

                tabs.forEach((otherTab) => {
                    const isActive = otherTab === tab;
                    otherTab.classList.toggle("is-active", isActive);
                    otherTab.setAttribute("aria-selected", String(isActive));
                });

                // Внутри каждого контейнера результата активна только одна панель
                panels.forEach((panel) => {
                    const isActive = panel.id === targetId;
                    panel.classList.toggle("is-active", isActive);
                    panel.hidden = !isActive;
                });
            });
        });
    });
}

// Навешивает делегированный обработчик клика для сворачивания/раскрытия секций результата.
function setupCollapsibleResultSections() {
    document.addEventListener("click", (event) => {
        const toggleButton = event.target.closest("[data-section-toggle]");
        if (!toggleButton) {
            return;
        }

        const section = toggleButton.closest(".result-section.is-collapsible");
        const body = section?.querySelector(".result-section-body");
        if (!section || !body) {
            return;
        }

        const nextCollapsed = !section.classList.contains("is-collapsed");
        section.classList.toggle("is-collapsed", nextCollapsed);
        section.classList.toggle("is-expanded", !nextCollapsed);
        body.hidden = nextCollapsed;
        toggleButton.setAttribute("aria-expanded", String(!nextCollapsed));
        toggleButton.setAttribute("title", nextCollapsed ? "Expand section" : "Collapse section");
    });
}

// Сбрасывает активное подключение и возвращает пользователя назад
function disconnectAndReturn() {
    sessionStorage.removeItem(STORAGE_KEY);
    setConnectionStatus("Connection cleared. Returning to the connection page...", "neutral", 900);
    window.setTimeout(() => {
        redirectToConnectPage();
    }, 700);
}

// Инициализирует рабочую страницу и обработчики форм
function initWorkspacePage() {
    const connection = loadConnection();
    if (!connection) {
        redirectToConnectPage();
        return;
    }

    connectionBadge.textContent = `Connected to database ${connection.database} (${connection.host}:${connection.port})`;
    setConnectionStatus(`Active connection to database ${connection.database}.`, "success");
    renderWorkspaceSchemaSummary(loadSchemaSummary());

    const analyzeRenderer = createResultRenderer({
        friendlyOutput: analyzeFriendlyOutput,
        jsonOutput: analyzeJsonOutput,
        overviewRenderer(payload) {
            renderWorkspaceSchemaSummary(payload.schema_summary);
            return renderAnalyzeOverview(payload);
        },
        errorTitle: "Analysis request failed.",
        fallbackErrorMessage: "The analysis request failed."
    });

    const optimizeRenderer = createResultRenderer({
        friendlyOutput: optimizeFriendlyOutput,
        jsonOutput: optimizeJsonOutput,
        overviewRenderer(payload) {
            renderWorkspaceSchemaSummary(payload.schema_summary);
            return renderOptimizeOverview(payload);
        },
        errorTitle: "Optimization request failed.",
        fallbackErrorMessage: "The optimization request failed."
    });

    disconnectButton.addEventListener("click", disconnectAndReturn);
    rowLimitInput?.addEventListener("input", normalizeRowLimitInput);
    rowLimitInput?.addEventListener("blur", normalizeRowLimitInput);

    // Отправляет вопрос на анализ и обновляет обе вкладки результата
    analyzeForm.addEventListener("submit", async (event) => {
        event.preventDefault();
        normalizeRowLimitInput();
        if (!analyzeForm.reportValidity()) {
            return;
        }

        await postJson(
            "/sql/analyze",
            {
                connection,
                question: document.getElementById("question").value.trim(),
                include_plan: document.getElementById("include-plan").checked,
                row_limit: Number(rowLimitInput.value)
            },
            analyzeRenderer,
            {
                pendingMessage: "Running analysis request...",
                successMessage: "Analysis request completed.",
                errorMessage: "Analysis request failed.",
                networkErrorMessage: "Analysis request failed before receiving a valid response."
            }
        );
    });

    // Отправляет SQL на оптимизацию и обновляет обе вкладки результата
    optimizeForm.addEventListener("submit", async (event) => {
        event.preventDefault();
        await postJson(
            "/sql/optimize",
            {
                connection,
                sql: document.getElementById("sql").value.trim(),
                include_index_advice: document.getElementById("include-index-advice").checked
            },
            optimizeRenderer,
            {
                pendingMessage: "Running optimization request...",
                successMessage: "Optimization request completed.",
                errorMessage: "Optimization request failed.",
                networkErrorMessage: "Optimization request failed before receiving a valid response."
            }
        );
    });
}

// Инициализирует вспомогательные механики страницы
initStatusMascot();
setupResultTabs();
setupCollapsibleResultSections();
initWorkspacePage();
