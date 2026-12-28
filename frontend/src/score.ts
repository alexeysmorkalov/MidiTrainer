export type Task = "transition" | "pulse";
export type Hit = { at: number; chord: boolean };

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
