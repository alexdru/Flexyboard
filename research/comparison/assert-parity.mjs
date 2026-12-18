import {readFileSync} from "node:fs";
const [referencePath, candidatePath, prefix = "parity-regression-"] = process.argv.slice(2);
if (!referencePath || !candidatePath) throw Error("node assert-parity.mjs reference/results.json candidate/results.json [prefix]");
const reference = JSON.parse(readFileSync(referencePath,"utf8"));
const candidate = JSON.parse(readFileSync(candidatePath,"utf8"));
const selected = reference.results.filter(s=>s.id.startsWith(prefix));
if (!selected.length) throw Error("No regression reference selected");
const differences=[];
for (const before of selected) {
    const after=candidate.results.find(s=>s.id===before.id);
    if (!after || before.checkpoints.length!==after.checkpoints.length) {
        differences.push(before.id+": missing/truncated checkpoints");continue;
    }
    for (const [index, checkpoint] of before.checkpoints.entries()) {
        const observed=after.checkpoints[index];
        if (checkpoint.name!==observed.name) differences.push(before.id+": checkpoint order");
        for (const field of ["text","selection","composing"])
            if (JSON.stringify(checkpoint.editor[field])!==JSON.stringify(observed.editor[field]))
                differences.push(before.id+"/"+checkpoint.name+"."+field);
    }
}
if (differences.length) throw Error("Observable parity regression: "+differences.join(", "));
console.log(selected.length+" regression scenarios matched all text/selection/composing checkpoints. Full equivalence is not inferred.");
