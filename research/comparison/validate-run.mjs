import {readFileSync} from "node:fs";
import {fileURLToPath} from "node:url";

export function validateRun(status, run) {
    if (status.complete !== true) throw Error("Incomplete instrumentation run: " + (status.failedScenario ?? "startup"));
    if (!run.results?.length || run.results.length !== status.scenarioCount) throw Error("Scenario count mismatch");
    for (const scenario of run.results) {
        if (!scenario.checkpoints?.some(c=>c.name==="final")) throw Error("Missing final checkpoint: " + scenario.id);
        if (scenario.events?.some(e=>e.injected !== true)) throw Error("Rejected injection: " + scenario.id);
        if (scenario.inputTrace && (scenario.imePid === run.environment.editorPid || !scenario.inputTrace.length))
            throw Error("Invalid IPC trace: " + scenario.id);
        const legacy = run.environment.legacyLayoutOverride;
        if (scenario.inputTrace && typeof legacy === "boolean" &&
            !scenario.inputTrace.some(e=>e.boundary==="native.options" && e.values[0]===Number(legacy)))
            throw Error("Unapplied constructor control: " + scenario.id);
    }
}
if (process.argv[1] === fileURLToPath(import.meta.url)) {
    const directory = process.argv[2];
    validateRun(JSON.parse(readFileSync(directory+"/status.json","utf8")),
        JSON.parse(readFileSync(directory+"/results.json","utf8")));
    console.log("Instrumentation complete; observations still require semantic comparison.");
}
