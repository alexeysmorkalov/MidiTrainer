import { Inputs, Monitor, noteName } from "./monitor.js";
export function setupInstrument(hit, lost, change) {
    const byId = (id) => document.getElementById(id);
    const connect = byId("useMidi");
    const virtual = byId("useScreen");
    const select = byId("midiPort");
    const status = byId("midiStatus");
    const live = byId("liveNotes");
    const monitor = new Monitor();
    let selected = false;
    let real = false;
    let access;
    let generation = 0;
    let last = "";
    function render() {
        connect.setAttribute("aria-pressed", String(real));
        virtual.setAttribute("aria-pressed", String(!real));
        byId("pads").hidden = real;
        byId("midiReadout").hidden = !real;
        live.textContent = [...monitor.keys.keys()].map(n => noteName(n % 128)).join("  ") || "—";
        byId("lastMidi").textContent = last || "Сыграйте среднее до · C4 (60)";
        byId("sustain").textContent = monitor.pedals.size ? "Педаль нажата" : "Педаль отпущена";
    }
    const inputs = new Inputs((bytes, time) => {
        const event = monitor.receive(bytes, time);
        if (!real || !event)
            return;
        if (event.note !== undefined && event.type === "Note On") {
            last = noteName(event.note) + " (" + event.note + ") · канал " + event.channel + " · velocity " + event.value;
            hit({ at: time, note: event.note, channel: event.channel });
        }
        render();
    }, () => {
        if (selected)
            lost();
        monitor.reset();
        selected = false;
        last = "";
        render();
    }, (list, port, error) => {
        selected = !!port;
        select.replaceChildren();
        if (!port) {
            const empty = new Option("Выберите вход", "");
            empty.disabled = true;
            select.add(empty);
        }
        list.forEach((p, i) => select.add(new Option(p.name || "Вход " + (i + 1), p.id)));
        select.value = port?.id ?? "";
        select.hidden = !list.length;
        status.textContent = port ? "MIDI подключён" : error ? "Ошибка входа. Выберите его заново." :
            "Ждём MIDI-вход. Проверьте OTG и адаптер.";
        render();
        change();
    });
    select.onchange = () => inputs.refresh(select.value);
    virtual.onclick = () => {
        generation++;
        real = false;
        inputs.stop();
        access = undefined;
        select.hidden = true;
        status.textContent = "";
        render();
        change();
    };
    connect.onclick = async () => {
        if (access) {
            inputs.refresh();
            return;
        }
        const token = ++generation;
        real = true;
        render();
        change();
        if (!isSecureContext || !navigator.requestMIDIAccess) {
            status.textContent = "Для MIDI откройте страницу в Chrome по HTTPS.";
            return;
        }
        status.textContent = "Разрешите доступ к MIDI без SysEx.";
        try {
            const result = await navigator.requestMIDIAccess({ sysex: false });
            if (token !== generation)
                return;
            access = result;
            inputs.start(result);
        }
        catch {
            if (token === generation)
                status.textContent = "Нет доступа. Проверьте разрешения сайта и нажмите MIDI ещё раз.";
        }
    };
    render();
    return {
        get real() { return real; },
        get ready() { return !real || selected; },
        lock(value) { connect.disabled = virtual.disabled = select.disabled = value; },
    };
}
