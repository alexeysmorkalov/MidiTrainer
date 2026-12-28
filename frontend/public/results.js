export function makeCode() {
    const alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    return Array.from(crypto.getRandomValues(new Uint8Array(16)), b => alphabet[b % 32]).join("");
}
export class Take {
    notes = [];
    pedal = [];
    start;
    code;
    overflow = false;
    add(event) {
        this.start ??= event.time;
        const at = Math.max(0, Math.round(event.time - this.start));
        this.code = undefined;
        if (at > 1800000)
            this.overflow = true;
        if (this.overflow)
            return;
        if (event.note === undefined) {
            if (this.pedal.length >= 100)
                this.overflow = true;
            else
                this.pedal.push({ atMs: at, value: event.value });
        }
        else if (event.duration !== undefined) {
            if (this.notes.length >= 100)
                this.overflow = true;
            else {
                const durationMs = at - Math.max(0, Math.round(event.time - event.duration - this.start));
                this.notes.push({ note: event.note, startMs: at - durationMs, durationMs, velocity: 96 });
            }
        }
    }
    snapshot() {
        this.code ??= makeCode();
        const notes = [...this.notes].sort((a, b) => a.startMs - b.startMs);
        return { code: this.code, body: JSON.stringify({ source: "virtual", notes, pedal: this.pedal }) };
    }
}
export async function upload({ code, body }) {
    const response = await fetch("/api/virtual-results", {
        method: "POST", body, credentials: "omit", redirect: "error",
        headers: { "Content-Type": "application/json", Authorization: "Bearer " + code },
        signal: AbortSignal.timeout(12000),
    });
    if (response.status !== 201 && response.status !== 204)
        throw new Error("upload");
    return code.match(/.{4}/g).join("-");
}
