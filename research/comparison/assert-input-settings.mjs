import assert from "node:assert/strict";
import {readFileSync} from "node:fs";
import {validateRun} from "./validate-run.mjs";

const directory = process.argv[2];
assert(directory?.includes("/run-"), "Pass the generated input-settings run directory");
const read = name => JSON.parse(readFileSync(directory + "/" + name + ".json", "utf8"));
const run = read("results");
validateRun(read("status"), run);
assert.equal(read("device").api, 37);
assert.notEqual(run.environment.forceEnglish, true);
assert.equal(run.environment.gestureLengthOverride ?? null, null, "Use stored swipe sensitivity");

const direction = new Map([[6, "left"], [7, "right"], [8, "down"], [9, "up"]]);
const samples = [];
const failures = [];
let checks = 0;
function check(name, actual, expected) {
    checks++;
    try { assert.deepEqual(actual, expected); }
    catch { failures.push({name, actual, expected}); }
}
function checkpoint(row, name) {
    return row.checkpoints.find(point => point.name === name);
}
function text(row, name) {
    return checkpoint(row, name).editor.text.toLowerCase();
}
function lastValues(row, boundary) {
    return row.inputTrace.findLast(entry => entry.boundary === boundary)?.values;
}
const byId = new Map(run.results.map(row => [row.id, row]));
const restricted = new Map([["password", 1], ["visible-password", 1], ["numeric-password", 1],
    ["no-suggestions", 5], ["email", 3]]);

for (const row of run.results) {
    const id = row.id;
    if (row.gestureProbes) {
        for (const probe of row.gestureProbes) {
            const start = row.events[probe.firstEvent];
            const end = row.events[probe.lastEvent];
            const final = checkpoint(row, probe.name);
            const trace = row.inputTrace.filter(event =>
                event.uptimeMs >= start.eventTime && event.uptimeMs <= final.uptimeMs);
            const routed = trace.filter(event => event.boundary === "router.dispatch")
                .map(event => direction.get(event.values[0])).filter(Boolean);
            const native = trace.filter(event => event.boundary === "native.onSwipe.result");
            const fallback = trace.filter(event => event.boundary === "router.fallback");
            const fling = trace.find(event => event.boundary === "detector.fling" &&
                event.values[3] === start.downTime);
            check(id + "/" + probe.name, routed, probe.expected === "none" ? [] : [probe.expected]);
            check(id + "/" + probe.name + "/native", native.length, routed.length);
            check(id + "/" + probe.name + "/fallback", fallback.length,
                native.filter(event => event.values[0] === 0).length);
            samples.push({id, probe: probe.name, expected: probe.expected, routed,
                nativeHandled: native.map(event => event.values[0] === 1),
                durationMs: end.eventTime - start.eventTime, fling: fling?.values,
                selection: final.editor.selection, composing: final.editor.composing});
        }
    }
    if (id.startsWith("field-")) {
        const enabled = id.endsWith("-true");
        const field = id.slice("field-".length, id.lastIndexOf("-"));
        const expected = restricted.get(field) ?? (enabled ? (field === "url" ? 2 : 0) : 5);
        check(id + "/nativeFieldType", lastValues(row, "native.configure")?.[0], expected);
        check(id + "/private", lastValues(row, "native.owner")?.[2],
            Number(field.endsWith("password") || field === "no-learning"));
        if (field === "no-suggestions") {
            check(id + "/literal", text(row, "final"), "keybaord ");
            check(id + "/correctionMode", lastValues(row, "native.configure")?.[1], 1);
            check(id + "/dictionaryCandidates", lastValues(row, "editor.policy")?.[4], 0);
            check(id + "/composing", checkpoint(row, "final").editor.composing, [-1, -1]);
        } else if (!enabled && !restricted.has(field)) {
            check(id + "/literal", text(row, "final").trim(), "keybaord");
        }
    }
    if (id.startsWith("punctuation-")) {
        const [, lang, doubleSetting, repeatSetting] = id.split("-");
        const seed = lang === "en" ? "hello" : "привет";
        check(id + "/native options", lastValues(row, "native.typingOptions")?.slice(0, 2),
            [Number(doubleSetting === "true"), Number(repeatSetting === "false")]);
        check(id + "/single", text(row, "single"), seed + " ");
        const double = doubleSetting === "true";
        const repeated = repeatSetting === "true";
        const suffix = double ? (repeated ? ".. " : ".  ") : "   ";
        const right = suffix + (double && repeated ? ".. " : ".  ");
        check(id + "/double", text(row, "double"), seed + (double ? ". " : "  "));
        check(id + "/triple", text(row, "triple"), seed + suffix);
        check(id + "/period", text(row, "period"), seed + suffix + ".");
        check(id + "/repeated right", text(row, "right"), seed + right);
        check(id + "/delete", text(row, "delete"), seed + right.slice(0, -1));
        check(id + "/replace selection", text(row, "replace"), seed[0] + seed.slice(2) + right.slice(0, -1));
        check(id + "/empty editor", text(row, "final"), " ");
        check(id + "/legacy", lastValues(row, "native.options")?.[0], 1);
    }
    if (id.startsWith("correction-")) {
        const [, lang, enabled] = id.split("-");
        const typed = lang === "en" ? "keybaord" : "првиет";
        const space = text(row, "space");
        check(id + "/typed", text(row, "typed"), typed);
        if (enabled === "false") check(id + "/space", space, typed + " ");
        else if (lang === "en") check(id + "/space", space, "keyboard ");
        else {
            // Exercise replacement and undo. The native Russian ranking is independent of the toggle.
            check(id + "/replacement", space.endsWith(" ") && space.trim() !== typed, true);
        }
        check(id + "/undo", text(row, "undo"), typed);
        check(id + "/native mode", lastValues(row, "native.configure")?.[0], enabled === "true" ? 0 : 5);
        check(id + "/Enter", text(row, "final").endsWith("\n"), true);
    }
    if (id === "candidate-en-off") {
        check(id + "/typed", text(row, "typed"), "keybaord");
        check(id + "/explicit choice", text(row, "final").trim(), "keyboard");
    }
    if (id.startsWith("backspace-undo-")) {
        const undo = id.endsWith("-true");
        check(id + "/corrected", text(row, "corrected"), "keyboard ");
        check(id + "/setting", lastValues(row, "native.typingOptions")?.[2], Number(undo));
        check(id + "/delete", text(row, "final"), undo ? "keybaord" : "keyboard");
    }
    if (id === "save-during-composing") {
        check(id + "/editor state", checkpoint(row, "after-save").editor, checkpoint(row, "before-save").editor);
        check(id + "/old owner still corrects", text(row, "before-reopen"), "keyboard ");
        check(id + "/reopened owner uses OFF", text(row, "final"), "keybaord ");
    }
    if (id.startsWith("switch-select-delete-")) {
        check(id + "/selection", checkpoint(row, "selected").editor.selection, [0, 16]);
        check(id + "/delete", text(row, "deleted"), "");
        check(id + "/next tap", text(row, "final"), "h");
        check(id + "/other remains empty", checkpoint(row, "final").otherEditor.text, "");
    }
    if (id === "probe-settings") {
        check(id + "/native mode", lastValues(row, "native.configure")?.[0], 5);
        check(id + "/settings", lastValues(row, "native.typingOptions")?.slice(1), [0, 0]);
    }
}
for (const lang of ["en", "ru"]) {
    const repeat = byId.get("punctuation-" + lang + "-true-true");
    const addSpace = byId.get("punctuation-" + lang + "-true-false");
    if (repeat && addSpace) check(lang + "/third space distinguishes settings",
        text(repeat, "triple") !== text(addSpace, "triple"), true);
}
assert(checks > 0, "No input settings observations matched");
console.log(JSON.stringify({checks, gestureProbes: samples.length, failures, samples}, null, 2));
process.exitCode = failures.length ? 1 : 0;
