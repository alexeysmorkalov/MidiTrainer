import { setupControl } from "./control.js";
import { setupInstrument } from "./instrument.js";
import { midiHits, score, target } from "./score.js";
const el = (id) => document.getElementById(id);
const input = (id) => el(id);
const task = el("task");
const tempo = input("tempo");
const start = el("start");
const cue = el("cue");
const summary = el("summaryLesson");
const notice = el("notice");
const retry = el("retry");
window.addEventListener("hashchange", () => location.reload());
const params = new URLSearchParams(location.hash.slice(1));
const writer = params.get("send") ?? "";
const linked = /^[a-f0-9]{64}$/.test(writer);
const initial = Number(params.get("bpm"));
if (initial >= 40 && initial <= 140 && Number.isInteger(initial))
    tempo.value = String(initial);
if (params.get("task") === "pulse")
    task.value = "pulse";
el("consent").hidden = !linked;
notice.textContent = linked ? "Задание по ссылке · после отправки напишите в чат «Готово»." :
    "Локальное занятие. Для передачи откройте ссылку преподавателя.";
const cells = Array.from({ length: 12 }, () => el("beats").appendChild(document.createElement("span")));
let audio;
let frame = 0;
let origin = Infinity;
let period = 0;
let hits = [];
let attacks = [];
let running = false;
let interrupted = false;
let pending = "";
let lastBeat = -5;
function updateStart() {
    start.disabled = !running && (!instrument.ready || retry.disabled);
}
const instrument = setupInstrument(attack => {
    const at = attack.at - origin;
    if (running && at >= -period / 2 && at < 11.5 * period && attacks.length < 1000) {
        attacks.push({ ...attack, at });
    }
}, () => {
    if (running) {
        finish(false);
        interrupted = true;
        cue.textContent = "Потерян MIDI-вход · попытка отменена";
    }
}, () => {
    if (interrupted && instrument.ready) {
        interrupted = false;
        preview();
    }
    updateStart();
});
function preview() {
    cells.forEach((cell, i) => {
        cell.textContent = target(task.value, i) ? "C" : "C4";
        cell.className = "";
    });
    cue.textContent = task.value === "pulse" ? "12 раз C4" : "8 раз C4 → 4 аккорда C";
    summary.textContent = "";
}
task.onchange = tempo.onchange = preview;
preview();
if (linked)
    setupControl(writer, () => ({
        task: task.value, bpm: tempo.valueAsNumber, running,
        source: !instrument.ready ? "waiting" : instrument.real ? "midi" : "screen",
    }), command => {
        task.value = command.task;
        tempo.value = String(command.bpm);
        preview();
    });
function scheduleClicks(ctx) {
    const first = ctx.currentTime + 0.25;
    origin = performance.now() + (first - ctx.currentTime + (ctx.outputLatency || 0)) * 1000 + 4 * period;
    for (let i = 0; i < 16; i++) {
        const at = first + i * period / 1000;
        const oscillator = ctx.createOscillator();
        const gain = ctx.createGain();
        oscillator.frequency.value = i % 4 === 0 ? 1400 : 900;
        gain.gain.setValueAtTime(0.18, at);
        gain.gain.exponentialRampToValueAtTime(0.0001, at + 0.045);
        oscillator.connect(gain).connect(ctx.destination);
        oscillator.start(at);
        oscillator.stop(at + 0.05);
    }
}
async function deliver() {
    if (!pending || retry.disabled)
        return;
    retry.disabled = true;
    start.disabled = true;
    notice.textContent = "Отправляем сводку…";
    try {
        const response = await fetch("/api/lessons", {
            method: "POST", body: pending, credentials: "omit", redirect: "error",
            headers: { Authorization: "Bearer " + writer, "Content-Type": "application/json" },
            signal: AbortSignal.timeout(10000),
        });
        if (response.status !== 201 && response.status !== 204)
            throw new Error();
        pending = "";
        notice.textContent = "Сводка отправлена. Напишите в чат «Готово».";
    }
    catch {
        notice.textContent = "Нет подтверждения. Повторите отправку до новой попытки.";
    }
    finally {
        retry.hidden = !pending;
        retry.disabled = false;
        updateStart();
    }
}
retry.onclick = deliver;
window.addEventListener("online", deliver);
function finish(done) {
    cancelAnimationFrame(frame);
    running = false;
    instrument.lock(false);
    origin = Infinity;
    void audio?.close();
    audio = undefined;
    task.disabled = tempo.disabled = input("auto").disabled = input("sound").disabled = false;
    start.textContent = "Повторить";
    document.body.classList.remove("playing");
    if (!done) {
        preview();
        cue.textContent = "Остановлено · результат не отправлен";
        return;
    }
    if (instrument.real)
        hits = midiHits(attacks, tempo.valueAsNumber);
    const result = score(task.value, tempo.valueAsNumber, hits);
    const offsets = result.offsetsMs.filter((v) => v !== null);
    const accurate = offsets.filter(v => Math.abs(v) <= 80).length;
    const error = offsets.reduce((sum, v) => sum + Math.abs(v), 0);
    cells.forEach((cell, i) => {
        const v = result.offsetsMs[i];
        cell.textContent = v === null ? "×" : (v > 0 ? "+" : "") + v;
        cell.className = v === null ? "miss" : Math.abs(v) <= 80 ? "good" : "late";
    });
    cue.textContent = "В ритме · " + accurate + " из 12";
    summary.textContent = [
        "Верных долей " + offsets.length + "/12", "пропусков " + (12 - offsets.length),
        "лишних нажатий " + result.extra + " (из них неверных " + result.wrong + ")",
        offsets.length ? "средняя ошибка " + Math.round(error / offsets.length) + " мс" : "",
    ].filter(Boolean).join(" · ") + ". Минус — раньше, плюс — позже (мс), × — нет верного нажатия. Допуск ±80 мс.";
    if (linked && input("auto").checked) {
        const id = crypto.randomUUID().replaceAll("-", "");
        pending = JSON.stringify({ ...result, id, source: instrument.real ? "midi" : "screen" });
        void deliver();
    }
    else
        notice.textContent = "Результат только на экране.";
}
function tick() {
    const i = Math.floor((performance.now() - origin) / period);
    if (performance.now() - origin >= 11.5 * period)
        return finish(true);
    if (i !== lastBeat && i >= -4) {
        lastBeat = i;
        cells.forEach((cell, index) => cell.classList.toggle("now", i === index));
        cue.textContent = i < 0 ? "Отсчёт · " + (-i) :
            (target(task.value, i) ? "Аккорд C" : "C4") + " · " + (i + 1) + "/12";
    }
    frame = requestAnimationFrame(tick);
}
start.onclick = async () => {
    if (running)
        return finish(false);
    if (!tempo.reportValidity())
        return;
    preview();
    pending = "";
    retry.hidden = true;
    notice.textContent = "";
    hits = [];
    attacks = [];
    instrument.lock(true);
    lastBeat = -5;
    period = 60000 / tempo.valueAsNumber;
    running = true;
    start.textContent = "Стоп";
    task.disabled = tempo.disabled = input("auto").disabled = input("sound").disabled = true;
    document.body.classList.add("playing");
    if (el(instrument.real ? "midiReadout" : "pads").getBoundingClientRect().bottom > innerHeight)
        el("options").scrollIntoView();
    if (input("sound").checked) {
        try {
            const ctx = audio = new AudioContext();
            await ctx.resume();
            if (ctx !== audio)
                return;
            scheduleClicks(ctx);
        }
        catch {
            if (!running)
                return;
            finish(false);
            cue.textContent = "Звук недоступен. Снимите отметку «Метроном».";
            return;
        }
    }
    else
        origin = performance.now() + 250 + 4 * period;
    tick();
};
document.addEventListener("visibilitychange", () => {
    if (document.hidden && running)
        finish(false);
});
for (const id of ["single", "triad"]) {
    const pad = el(id);
    const tap = (time) => {
        const at = time - origin;
        if (instrument.real || !running || at < -period / 2 || at >= 11.5 * period || hits.length >= 1000)
            return;
        hits.push({ at, chord: id === "triad" });
        pad.animate([{ background: "#6cf0bc" }, { background: "#28323e" }], 140);
    };
    pad.onpointerdown = e => { if (e.button === 0)
        tap(e.timeStamp); };
    pad.onclick = e => { if (!e.detail)
        tap(e.timeStamp); };
}
