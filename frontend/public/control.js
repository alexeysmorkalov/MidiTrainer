export function setupControl(writer, state, apply) {
    const box = document.getElementById("remote");
    const label = document.getElementById("remoteStatus");
    document.getElementById("remotePanel").hidden = false;
    const tab = crypto.randomUUID().replaceAll("-", "");
    let ack = "";
    let timer = 0;
    let generation = 0;
    let message = "";
    async function poll(epoch) {
        if (epoch !== generation)
            return;
        let delay = 2000;
        try {
            const current = state();
            if (document.hidden || !Number.isInteger(current.bpm) || current.bpm < 40 || current.bpm > 140) {
                label.textContent = "Пауза связи · проверьте темп и видимость вкладки";
                return;
            }
            const sent = performance.now();
            const response = await fetch("/api/lesson-control", {
                method: "POST", credentials: "omit", redirect: "error", cache: "no-store",
                headers: { Authorization: "Bearer " + writer, "Content-Type": "application/json" },
                body: JSON.stringify({ ...current, tab, ack }), signal: AbortSignal.timeout(5000),
            });
            if (epoch !== generation)
                return;
            if (response.status === 409) {
                label.textContent = "Канал занят другой вкладкой. Закройте её и подождите 10 секунд.";
                return;
            }
            if (!response.ok)
                throw new Error();
            const data = await response.json();
            if (epoch !== generation || document.hidden)
                return;
            const cmd = data.command;
            if (!cmd || cmd.bpm !== current.bpm || cmd.task !== current.task)
                message = "";
            label.textContent = message || "Связь с сервером есть · жду задание";
            if (!cmd || cmd.tab !== tab || cmd.state !== "pending" || cmd.id === ack)
                return;
            if (state().running) {
                label.textContent = "Новое задание после текущей попытки";
                return;
            }
            if (Date.parse(cmd.until) - Date.parse(data.now) <= performance.now() - sent)
                return;
            apply(cmd);
            ack = cmd.id;
            message = "Задание принято · " + cmd.bpm + " BPM";
            label.textContent = message;
            delay = 0;
        }
        catch {
            if (epoch === generation)
                label.textContent = "Нет связи · можно заниматься локально";
        }
        finally {
            if (epoch === generation)
                timer = window.setTimeout(() => poll(epoch), delay);
        }
    }
    box.onchange = () => {
        generation++;
        clearTimeout(timer);
        label.textContent = box.checked ? "Подключаемся…" : "Управление выключено";
        if (box.checked)
            void poll(generation);
    };
}
