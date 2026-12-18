// Read observed synthetic traces; never modify editor source or result files.
import {readFileSync} from "node:fs";
const [originalPath, flexyboardPath] = process.argv.slice(2);
if (!originalPath || !flexyboardPath) throw Error("node compare.mjs original/results.json flexyboard/results.json");
const original = JSON.parse(readFileSync(originalPath, "utf8"));
const flexyboard = JSON.parse(readFileSync(flexyboardPath, "utf8"));
const rows = original.results.map(a => {
    const b = flexyboard.results.find(x => x.id === a.id);
    const differences = [];
    for (const [index, before] of a.checkpoints.entries()) {
        const after = b?.checkpoints[index];
        for (const field of ["text", "selection", "composing"]) {
            if (JSON.stringify(before.editor[field]) !== JSON.stringify(after?.editor[field]))
                differences.push(before.name + "." + field);
        }
        if (JSON.stringify(before.otherEditor) !== JSON.stringify(after?.otherEditor))
            differences.push(before.name + ".otherEditor");
    }
    return {
        id: a.id,
        original: a.checkpoints.at(-1).editor,
        flexyboard: b?.checkpoints.at(-1).editor ?? null,
        observedEditorStatesEqual: differences.length === 0,
        inputConnectionOperationSequenceEqual: b ? JSON.stringify(a.operations.map(x => [x.operation, x.arguments])) ===
            JSON.stringify(b.operations.map(x => [x.operation, x.arguments])) : false,
        differences,
        status: differences.length ? "FAIL" : "PENDING",
        reason: differences.length ? "Observed editor-state difference; classification requires review." :
            "Editor states match; native selected suggestions/configuration not fully observable.",
        evidence: {original: originalPath + "#" + a.id, flexyboard: flexyboardPath + "#" + a.id}
    };
});
console.log(JSON.stringify({schema:1, note:"No full equivalence PASS inferred from text equality.", rows}, null, 2));
