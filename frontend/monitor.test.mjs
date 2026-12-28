import test from "node:test";
import assert from "node:assert/strict";
import { Monitor, Inputs, noteName } from "./public/monitor.js";

test("Note On с нулевой скоростью завершает ноту, лишний Off без длительности", () => {
  const m = new Monitor();
  assert.equal(noteName(60), "C4");
  assert.equal(noteName(61), "C♯4");
  assert.deepEqual(m.receive([0x90, 60, 110], 0),
    { type: "Note On", channel: 1, note: 60, value: 110, time: 0, duration: undefined });
  assert.deepEqual(m.receive([0x90, 60, 0], 35),
    { type: "Note Off", channel: 1, note: 60, value: 0, time: 35, duration: 35 });
  assert.equal(m.keys.size, 0);
  assert.equal(m.receive([0x80, 60, 48], 36).duration, undefined);
});

test("повторы FIFO, аккорд и независимые каналы", () => {
  const m = new Monitor();
  for (const n of [60, 64, 67]) m.receive([0x90, n, 80], 1);
  m.receive([0x9f, 60, 50], 2);
  m.receive([0x90, 60, 70], 3);
  assert.equal(m.keys.size, 4);
  assert.equal(m.receive([0x80, 60, 20], 10).duration, 9);
  assert.equal(m.keys.size, 4);
  assert.equal(m.receive([0x90, 60, 0], 20).duration, 17);
  assert.equal(m.receive([0x8f, 60, 0], 30).duration, 28);
  assert.deepEqual([...m.keys.keys()], [64, 67]);
});

test("CC64 не продлевает нажатие, порог 64, другие сообщения игнорируются", () => {
  const m = new Monitor();
  m.receive([0x90, 70, 127], 1);
  m.receive([0xb0, 64, 64], 2);
  m.receive([0xb1, 64, 127], 3);
  assert.equal(m.receive([0x80, 70, 0], 5).duration, 4);
  assert.equal(m.keys.size, 0);
  assert.deepEqual([...m.pedals], [1, 2]);
  m.receive([0xb0, 64, 63], 6);
  assert.deepEqual([...m.pedals], [2]);
  for (const bytes of [[0xb1, 1, 0], [0xfe], [0x90, 60], [0xf8]]) {
    assert.equal(m.receive(bytes, 7), undefined);
  }
});

function port(id) {
  return { id, state: "connected", async open() {}, async close() {},
    send(data) { this.onmidimessage?.({ data: new Uint8Array(data), timeStamp: 42 }); } };
}

test("смена, потеря и возврат входа без старых обработчиков и двойных событий", async () => {
  const a = port("a"), b = port("b");
  const access = { inputs: new Map([["a", a], ["b", b]]) };
  const m = new Monitor();
  const log = [];
  const inputs = new Inputs((bytes, time) => log.push(m.receive(bytes, time)),
    () => m.reset(), () => {});
  inputs.start(access);
  await Promise.resolve();
  const note = [0x90, 60, 100];
  a.send(note);
  a.send([0xb0, 64, 127]);
  inputs.refresh("b");
  assert.equal(a.onmidimessage, null);
  assert.equal(m.keys.size + m.pedals.size, 0);
  await Promise.resolve();
  b.send(note);
  const stale = b.onmidimessage;
  b.state = "disconnected";
  access.onstatechange();
  assert.equal(m.keys.size, 0);
  assert.equal(b.onmidimessage, null);
  a.send(note);
  const replacement = port("b");
  access.inputs.set("b", replacement);
  access.onstatechange();
  access.onstatechange();
  await Promise.resolve();
  stale({ data: note, timeStamp: 20 });
  replacement.send(note);
  assert.equal(log.length, 4);
  assert.equal(log.at(-1).time, 42);
  inputs.stop();
  assert.equal(access.onstatechange, null);
  assert.equal(replacement.onmidimessage, null);
  assert.equal(m.keys.size, 0);
});

test("ожидание первого устройства и ошибка открытия", async () => {
  const access = { inputs: new Map() };
  let failed;
  const inputs = new Inputs(() => {}, () => {}, (_, __, error) => { failed = error; });
  inputs.start(access);
  const a = port("a");
  a.open = async () => { throw new Error("busy"); };
  access.inputs.set("a", a);
  access.onstatechange();
  await new Promise(resolve => setImmediate(resolve));
  assert.equal(failed, true);
  assert.equal(a.onmidimessage, null);
});

test("позднее завершение открытия не возвращает предыдущий вход", async () => {
  const a = port("a"), b = port("b");
  let finish;
  a.open = () => new Promise(resolve => { finish = resolve; });
  const inputs = new Inputs(() => {}, () => {}, () => {});
  inputs.start({ inputs: new Map([["a", a], ["b", b]]) });
  inputs.refresh("b");
  finish();
  await Promise.resolve();
  assert.equal(a.onmidimessage, null);
  assert.equal(typeof b.onmidimessage, "function");
});

import { Take, upload } from "./public/results.js";

test("попытка сохраняет порядок атак, аккорд, длительности и педаль", () => {
  const take = new Take();
  const monitor = new Monitor();
  for (const [time, bytes] of [
    [50, [144, 60, 96]], [60, [144, 64, 96]], [60, [144, 67, 96]],
    [61, [176, 64, 127]], [70, [128, 64, 0]], [80, [128, 67, 0]], [90, [128, 60, 0]],
  ]) take.add(monitor.receive(bytes, time));
  const report = JSON.parse(take.snapshot().body);
  assert.deepEqual(report.notes.map(n => [n.note, n.startMs, n.durationMs]),
    [[60, 0, 40], [64, 10, 10], [67, 10, 20]]);
  assert.deepEqual(report.pedal, [{ atMs: 11, value: 127 }]);
  assert.equal(report.source, "virtual");
});

test("после обрыва связи повторяем тот же POST с тем же кодом", async t => {
  const take = new Take();
  take.add({ time: 0, note: 60, value: 96 });
  take.add({ time: 25, note: 60, duration: 25, value: 0 });
  let first;
  t.mock.method(globalThis, "fetch", async (url, opts) => {
    assert.equal(url, "/api/virtual-results");
    const payload = [opts.headers.Authorization, opts.body];
    if (!first) {
      first = payload;
      throw new Error("offline");
    }
    assert.deepEqual(payload, first);
    return new Response(null, { status: 204 });
  });
  await assert.rejects(upload(take.snapshot()));
  assert.match(await upload(take.snapshot()), /^[A-HJ-NP-Z2-9]{4}(-[A-HJ-NP-Z2-9]{4}){3}$/);
  take.add({ time: 30, value: 127 });
  assert.notEqual("Bearer " + take.snapshot().code, first[0]);
  for (let i = 0; i < 101; i++) take.add({ time: 40, value: 0 });
  assert.ok(take.overflow);
});

import { score, target } from "./public/score.js";

test("12 долей с переходом на аккорды, раннее и позднее касание", () => {
  const hits = Array.from({length: 12}, (_, i) => ({at: i * 800, chord: i >= 8}));
  assert.deepEqual(score("transition", 75, hits).offsetsMs, Array(12).fill(0));
  hits[0].at -= 65;
  hits[8].at += 130;
  hits[9].chord = false;
  hits.splice(10, 1);
  hits.push({at: 805, chord: false});
  const result = score("transition", 75, hits);
  assert.deepEqual(result.offsetsMs, [-65,0,0,0,0,0,0,0,130,null,null,0]);
  assert.equal(result.extra, 2);
  assert.equal(result.wrong, 1);
  assert.equal(target("pulse", 10), false);
  assert.equal(score("pulse", 120, [{at: 4500, chord: false}]).offsetsMs[9], 0);
});

import { midiHits } from "./public/score.js";

test("MIDI — 8 атак C4, затем 4 аккорда с разбросом нажатий", () => {
  const notes = [];
  for (let i = 0; i < 12; i++) {
    const pitches = i < 8 ? [60] : [67, 60, 64];
    pitches.forEach((note, j) => notes.push({ note, at: i * 800 + j * 30, channel: 1 }));
  }
  const result = score("transition", 75, midiHits(notes, 75));
  assert.deepEqual(result.offsetsMs, Array(12).fill(0));
  assert.equal(result.extra, 0);
});

test("MIDI — чужая нота, повтор, неполное трезвучие и разные каналы", () => {
  const notes = [[0, 61], [800, 60], [814, 60], [6400, 60], [6420, 64], [6440, 67, 2],
                 [7200, 60], [7210, 64], [7320, 67], [8000, 60], [8010, 64], [8020, 67], [8030, 70]];
  const hits = midiHits(notes.map(([at, note, channel = 1]) => ({at, note, channel})), 75);
  const result = score("transition", 75, hits);
  assert.equal(result.offsetsMs[1], 0);
  assert.equal(result.offsetsMs.filter(v => v !== null).length, 1);
  assert.equal(result.wrong, 6);
  assert.equal(result.extra, 7);
});
