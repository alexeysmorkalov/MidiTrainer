export function target(task, i) {
    return task === "transition" && i >= 8;
}
export function score(task, bpm, hits) {
    const period = 60000 / bpm;
    const offsetsMs = Array(12).fill(null);
    let wrong = 0;
    for (const hit of hits) {
        const i = Math.round(hit.at / period);
        if (i < 0 || i >= 12)
            continue;
        if (hit.chord !== target(task, i)) {
            wrong++;
            continue;
        }
        const offset = Math.round(hit.at - i * period);
        const old = offsetsMs[i];
        if (old === null || Math.abs(offset) < Math.abs(old))
            offsetsMs[i] = offset;
    }
    const matched = offsetsMs.filter(v => v !== null).length;
    return { task, bpm, offsetsMs, extra: hits.length - matched, wrong };
}
// Group only fresh Note On attacks. A pedal or a held key cannot complete a triad.
export function midiHits(attacks, bpm) {
    const period = 60000 / bpm;
    const groups = [];
    for (const attack of [...attacks].sort((a, b) => a.at - b.at)) {
        const group = groups.at(-1);
        if (group && attack.at - group[0].at <= 90 &&
            attack.channel === group[0].channel &&
            Math.round(attack.at / period) === Math.round(group[0].at / period) &&
            !group.some(n => n.note === attack.note)) {
            group.push(attack);
        }
        else {
            groups.push([attack]);
        }
    }
    return groups.map(group => {
        const notes = group.map(n => n.note).sort((a, b) => a - b).join(",");
        return { at: group[0].at, chord: notes === "60" ? false : notes === "60,64,67" ? true : null };
    });
}
