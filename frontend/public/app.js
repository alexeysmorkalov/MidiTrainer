import { Take, upload } from "./results.js";
import { Inputs, Monitor, noteName } from "./monitor.js";
const el = (id) => document.getElementById(id);
const button = (id) => el(id);
const ports = el("ports");
const connect = button("connect");
const pedal = button("pedal");
const events = el("events");
const headings = document.querySelectorAll("th");
const keyboard = el("keyboard");
const monitor = new Monitor();
const supported = typeof navigator.requestMIDIAccess === "function";
const ready = window.isSecureContext && supported;
let testing = false;
let source = "";
let request = 0;
let take = new Take();
let busy = false;
let sent = false;
function showTake() {
    el("share").hidden = !testing;
    el("summary").textContent = take.overflow
        ? "Лимит попытки исчерпан. Очистите журнал."
        : "Нот в тесте · " + take.notes.length + " из 100";
    button("send").disabled = busy || sent || take.overflow || !take.notes.length || !!monitor.keys.size;
    button("send").textContent = busy ? "Отправляем…" : sent ? "Отправлено" : "Отправить преподавателю";
}
function newTake() {
    take = new Take();
    sent = false;
    el("receipt").textContent = el("code").textContent = "";
    el("copy").hidden = true;
    showTake();
}
button("send").onclick = async () => {
    const current = take;
    busy = true;
    button("clear").disabled = true;
    el("code").textContent = el("receipt").textContent = "";
    el("copy").hidden = true;
    showTake();
    try {
        const code = await upload(current.snapshot());
        if (current !== take)
            return;
        sent = true;
        el("receipt").textContent = "Пришлите код в чат с преподавателем для разбора. Любой, у кого есть код, может прочитать результат.";
        el("code").textContent = code;
        el("copy").hidden = false;
    }
    catch {
        if (current === take)
            el("receipt").textContent = "Нет подтверждения. Повторите отправку через несколько секунд.";
    }
    finally {
        busy = false;
        button("clear").disabled = !events.rows.length || (testing && !!monitor.keys.size);
        showTake();
    }
};
button("copy").onclick = async () => {
    try {
        await navigator.clipboard.writeText(el("code").textContent);
        el("receipt").textContent = "Код скопирован. Вставьте его в чат.";
    }
    catch {
        el("receipt").textContent = "Выделите и скопируйте код вручную.";
    }
};
function check(id, label, ok) {
    el(id).textContent = label;
    el(id).classList.toggle("ok", ok);
}
check("secure", isSecureContext ? "Защищённый контекст" : "Нужен HTTPS", isSecureContext);
check("support", supported ? "Web MIDI доступен" : "Нет Web MIDI", supported);
function status(title, hint) {
    el("status").textContent = title;
    el("hint").textContent = hint;
}
const keys = new Map();
function draw() {
    const notes = new Set([...monitor.keys.keys()].map(key => key % 128));
    for (const [note, key] of keys)
        key.classList.toggle("down", notes.has(note));
    el("count").textContent = String(notes.size);
    el("active").textContent = [...notes].sort((a, b) => a - b).map(noteName).join("  ") || "—";
    pedal.setAttribute("aria-pressed", String(monitor.pedals.size > 0));
}
function reset() {
    monitor.reset();
    draw();
}
function receive(bytes, time) {
    const event = monitor.receive(bytes, time);
    if (!event)
        return;
    if (testing) {
        if (sent) {
            take = new Take();
            sent = false;
            el("receipt").textContent = "Код предыдущей попытки";
        }
        take.add(event);
        showTake();
    }
    draw();
    const row = events.insertRow(0);
    row.className = event.type === "Note On" ? "on" : event.type.startsWith("CC") ? "cc" : "";
    const fields = [
        (time / 1000).toFixed(3), event.type,
        event.note === undefined ? "—" : noteName(event.note) + " / " + event.note,
        event.channel, event.value, event.duration === undefined ? "—" : Math.round(event.duration), source,
    ];
    fields.forEach((value, i) => {
        const cell = row.insertCell();
        cell.dataset.label = headings[i].textContent;
        cell.textContent = String(value);
    });
    if (events.rows.length > 200)
        events.deleteRow(-1);
    el("empty").hidden = true;
    button("clear").disabled = testing && (!!monitor.keys.size || busy);
}
button("clear").onclick = () => {
    if (testing)
        reset();
    newTake();
    events.replaceChildren();
    el("empty").hidden = false;
    button("clear").disabled = true;
};
const inputs = new Inputs(receive, reset, (list, selected, error) => {
    ports.replaceChildren();
    if (!selected) {
        const placeholder = new Option("Выберите вход", "");
        placeholder.disabled = true;
        ports.add(placeholder);
    }
    list.forEach((p, i) => ports.add(new Option(p.name || "Вход " + (i + 1), p.id)));
    ports.hidden = !list.length;
    ports.value = selected?.id ?? "";
    if (selected) {
        source = ports.selectedOptions[0].text;
        status("MIDI подключён", "Сыграйте ноту на инструменте.");
    }
    else {
        status(error ? "Не удалось открыть вход" : "Ожидание MIDI-входа", "Подключите адаптер или выберите другой вход.");
    }
});
ports.onchange = () => inputs.refresh(ports.value);
function mode(test) {
    request++;
    holds.clear();
    inputs.stop();
    testing = test;
    button("clear").disabled = !events.rows.length;
    newTake();
    for (const key of keys.values())
        key.disabled = !test;
    pedal.disabled = !test;
    el("test").setAttribute("aria-pressed", String(test));
    el("real").setAttribute("aria-pressed", String(!test));
    ports.hidden = el("disconnect").hidden = true;
    connect.hidden = test || !ready;
    connect.disabled = false;
    el("chord").hidden = !test;
    if (test) {
        source = "Тест";
        status("Тестовый ввод", "Удерживайте клавиши или аккорд. Разрешения не нужны.");
    }
    else if (!ready) {
        status(isSecureContext ? "Web MIDI недоступен" : "Нужен защищённый контекст", "Откройте страницу в Chrome по HTTPS или выберите тестовый ввод.");
    }
    else {
        status("Инструмент не подключён", "Подключите USB–MIDI адаптер и разрешите доступ к MIDI.");
    }
}
button("test").onclick = () => { if (!testing)
    mode(true); };
button("real").onclick = () => { if (testing)
    mode(false); };
button("disconnect").onclick = () => mode(false);
connect.onclick = async () => {
    const token = ++request;
    connect.disabled = true;
    status("Запрос доступа", "Разрешите браузеру использовать MIDI без SysEx.");
    try {
        const access = await navigator.requestMIDIAccess({ sysex: false });
        if (token !== request)
            return;
        connect.hidden = true;
        el("disconnect").hidden = false;
        inputs.start(access);
    }
    catch {
        if (token !== request)
            return;
        mode(false);
        status("Нет доступа к MIDI", "Проверьте разрешения сайта или выберите тестовый ввод.");
    }
};
// Pointer capture keeps each finger paired with its own release, even off the key.
const holds = new Map();
function press(id, notes) {
    if (!testing || busy || holds.has(id))
        return;
    holds.set(id, notes);
    const time = performance.now();
    for (const note of notes)
        receive([0x90, note, 96], time);
}
function release(id) {
    const notes = holds.get(id);
    if (!notes)
        return;
    holds.delete(id);
    const time = performance.now();
    for (const note of notes)
        receive([0x80, note, 0], time);
}
function bind(key, notes) {
    key.onpointerdown = e => {
        if (e.button !== 0 || !testing)
            return;
        key.setPointerCapture(e.pointerId);
        press(e.pointerId, notes);
    };
    key.onlostpointercapture = key.onpointerup = key.onpointercancel = e => release(e.pointerId);
    key.onkeydown = e => {
        if (e.key === " " || e.key === "Enter") {
            e.preventDefault();
            press(key, notes);
        }
    };
    key.onkeyup = key.onblur = () => release(key);
    key.onclick = e => {
        if (e.detail === 0) {
            press(key, notes);
            release(key);
        }
    };
}
let white = 0;
for (let note = 48; note <= 84; note++) {
    const key = document.createElement("button");
    const name = noteName(note);
    key.setAttribute("aria-label", name);
    if (name.includes("♯")) {
        key.className = "black";
        key.style.setProperty("--position", String(white));
    }
    else {
        white++;
        if (note % 12 === 0)
            key.textContent = name;
    }
    bind(key, [note]);
    keys.set(note, key);
    keyboard.append(key);
}
bind(button("chord"), [60, 64, 67]);
pedal.onclick = () => !busy && receive([0xb0, 64, monitor.pedals.size ? 0 : 127], performance.now());
window.addEventListener("blur", () => {
    for (const id of holds.keys())
        release(id);
});
mode(false);
