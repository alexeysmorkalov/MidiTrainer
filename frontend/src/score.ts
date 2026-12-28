export type Task = "transition" | "pulse";
export type Hit = { at: number; chord: boolean | null };

export function target(task: Task, i: number) {
  return task === "transition" && i >= 8;
}

export function score(task: Task, bpm: number, hits: Hit[]) {
  const period = 60000 / bpm;
  const offsetsMs: (number | null)[] = Array(12).fill(null);
  let wrong = 0;
  for (const hit of hits) {
    const i = Math.round(hit.at / period);
    if (i < 0 || i >= 12) continue;
    if (hit.chord !== target(task, i)) {
      wrong++;
      continue;
    }
    const offset = Math.round(hit.at - i * period);
    const old = offsetsMs[i];
    if (old === null || Math.abs(offset) < Math.abs(old)) offsetsMs[i] = offset;
  }
  const matched = offsetsMs.filter(v => v !== null).length;
  return { task, bpm, offsetsMs, extra: hits.length - matched, wrong };
}

export type Attack = { at: number; note: number; channel: number };

// Group only fresh Note On attacks. A pedal or a held key cannot complete a triad.
export function midiHits(attacks: Attack[], bpm: number): Hit[] {
  const period = 60000 / bpm;
  const groups: Attack[][] = [];
  for (const attack of [...attacks].sort((a, b) => a.at - b.at)) {
    const group = groups.at(-1);
    if (group && attack.at - group[0].at <= 90 &&
        attack.channel === group[0].channel &&
        Math.round(attack.at / period) === Math.round(group[0].at / period) &&
        !group.some(n => n.note === attack.note)) {
      group.push(attack);
    } else {
      groups.push([attack]);
    }
  }
  return groups.map(group => {
    const notes = group.map(n => n.note).sort((a, b) => a - b).join(",");
    return { at: group[0].at, chord: notes === "60" ? false : notes === "60,64,67" ? true : null };
  });
}
