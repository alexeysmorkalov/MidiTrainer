const names = ["C", "C♯", "D", "D♯", "E", "F", "F♯", "G", "G♯", "A", "A♯", "B"];
export function noteName(note) {
    return names[note % 12] + (Math.floor(note / 12) - 1);
}
export class Monitor {
    // Each release ends the oldest matching press, independently per channel.
    keys = new Map();
    pedals = new Set();
    reset() {
        this.keys.clear();
        this.pedals.clear();
    }
    receive(data, time) {
        const [status, code, value] = data;
        if (data.length !== 3 || code > 127 || value > 127)
            return;
        const channel = (status & 15) + 1;
        const kind = status >> 4;
        if (kind === 11 && code === 64) {
            const down = value >= 64;
            if (down)
                this.pedals.add(channel);
            else
                this.pedals.delete(channel);
            return { type: down ? "CC64 ↓" : "CC64 ↑", channel, time, value };
        }
        if (kind !== 8 && kind !== 9)
            return;
        const key = (channel - 1) * 128 + code;
        const starts = this.keys.get(key) ?? [];
        const on = kind === 9 && value !== 0;
        let duration;
        if (on) {
            starts.push(time);
            this.keys.set(key, starts);
        }
        else {
            const start = starts.shift();
            if (start !== undefined)
                duration = Math.max(0, time - start);
            if (!starts.length)
                this.keys.delete(key);
        }
        return { type: on ? "Note On" : "Note Off", channel, time, value, note: code, duration };
    }
}
export class Inputs {
    receive;
    reset;
    render;
    current;
    generation = 0;
    failed = false;
    preferred;
    access;
    constructor(receive, reset, render) {
        this.receive = receive;
        this.reset = reset;
        this.render = render;
    }
    start(access) {
        this.stop();
        this.access = access;
        access.onstatechange = () => this.sync();
        this.refresh();
    }
    stop() {
        if (this.access)
            this.access.onstatechange = null;
        this.access = undefined;
        this.preferred = undefined;
        this.detach();
    }
    detach() {
        this.generation++;
        this.failed = false;
        const old = this.current;
        this.current = undefined;
        if (old) {
            old.onmidimessage = null;
            void old.close().catch(() => { });
        }
        this.reset();
    }
    refresh(id = this.preferred) {
        this.failed = false;
        this.preferred = id;
        this.sync();
    }
    sync() {
        const id = this.preferred;
        if (!this.access)
            return;
        const ports = [...this.access.inputs.values()].filter(p => p.state === "connected");
        const next = id === undefined ? ports[0] : ports.find(p => p.id === id);
        this.preferred = next?.id ?? id;
        if (!next)
            this.failed = false;
        if (this.failed) {
            this.render(ports, undefined, true);
            return;
        }
        if (next !== this.current) {
            this.detach();
            this.current = next;
            if (next) {
                // A port can disappear or be reselected while open() is pending.
                const generation = this.generation;
                void next.open().then(() => {
                    if (generation !== this.generation)
                        return;
                    next.onmidimessage = event => {
                        if (generation === this.generation && event.data) {
                            this.receive(event.data, event.timeStamp);
                        }
                    };
                    this.sync();
                }).catch(() => {
                    if (generation !== this.generation)
                        return;
                    this.detach();
                    this.failed = true;
                    this.sync();
                });
            }
        }
        this.render(ports, next?.onmidimessage ? next : undefined);
    }
}
