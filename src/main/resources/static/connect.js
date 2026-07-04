// Ссылки на элементы страницы подключения
const connectionForm = document.getElementById("connection-form");
const connectButton = document.getElementById("connect-button");
const connectionStatus = document.getElementById("connection-status");
const connectionStatusText = document.getElementById("connection-status-text");
const statusMascot = document.getElementById("status-mascot");

const STORAGE_KEY = "sqlAssistant.connection";
const SCHEMA_STORAGE_KEY = "sqlAssistant.schemaSummary";
const STATUS_AUTO_HIDE_MS = 6000;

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

// Собирает параметры подключения из формы
function getConnection() {
    return {
        host: connectionForm.host.value.trim(),
        port: Number(connectionForm.port.value),
        database: connectionForm.database.value.trim(),
        username: connectionForm.username.value.trim(),
        password: connectionForm.password.value
    };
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

// Восстанавливает ранее сохраненное подключение из sessionStorage
function restoreSavedConnection() {
    const rawConnection = sessionStorage.getItem(STORAGE_KEY);
    if (!rawConnection) {
        return;
    }

    try {
        const savedConnection = JSON.parse(rawConnection);
        if (!savedConnection || typeof savedConnection !== "object") {
            return;
        }

        connectionForm.host.value = typeof savedConnection.host === "string" ? savedConnection.host : connectionForm.host.value;
        connectionForm.port.value = Number.isFinite(Number(savedConnection.port)) ? Number(savedConnection.port) : connectionForm.port.value;
        connectionForm.database.value = typeof savedConnection.database === "string"
            ? savedConnection.database
            : connectionForm.database.value;
        connectionForm.username.value = typeof savedConnection.username === "string"
            ? savedConnection.username
            : connectionForm.username.value;
        connectionForm.password.value = typeof savedConnection.password === "string"
            ? savedConnection.password
            : connectionForm.password.value;
    } catch {
        sessionStorage.removeItem(STORAGE_KEY);
    }
}

// Проверяет подключение к базе и открывает рабочую страницу
async function connectToDatabase() {
    if (!connectionForm.reportValidity()) {
        return;
    }

    const connection = getConnection();
    connectButton.disabled = true;
    setConnectionStatus(`Connecting to database ${connection.database}...`, "neutral", 0);

    try {
        const response = await fetch("/sql/connect", {
            method: "POST",
            headers: { "Content-Type": "application/json" },
            body: JSON.stringify(connection)
        });
        const raw = await response.text();
        let payload = null;
        try {
            payload = JSON.parse(raw);
        } catch {
            payload = null;
        }

        // При успешной проверке сохраняем подключение и открываем рабочую область
        if (response.ok) {
            const database = payload?.database ?? connection.database;
            sessionStorage.setItem(STORAGE_KEY, JSON.stringify(connection));
            if (payload?.schema_summary) {
                sessionStorage.setItem(SCHEMA_STORAGE_KEY, JSON.stringify(payload.schema_summary));
            } else {
                sessionStorage.removeItem(SCHEMA_STORAGE_KEY);
            }
            setConnectionStatus(`Connected to database ${database}. Opening the workspace...`, "success", 1200);
            window.setTimeout(() => {
                window.location.href = "/workspace.html";
            }, 900);
            return;
        }

        const details = typeof payload?.message === "string" ? ` ${payload.message}` : "";
        setConnectionStatus(`Could not connect to database ${connection.database}.${details}`, "error");
    } catch {
        setConnectionStatus(`Could not connect to database ${connection.database}.`, "error");
    } finally {
        connectButton.disabled = false;
    }
}

// Обрабатывает отправку формы подключения
connectionForm.addEventListener("submit", async (event) => {
    event.preventDefault();
    await connectToDatabase();
});

// Инициализирует состояние страницы подключения
initStatusMascot();
restoreSavedConnection();
setConnectionStatus('Enter connection details and click "Connect to database".', "neutral", 0);
