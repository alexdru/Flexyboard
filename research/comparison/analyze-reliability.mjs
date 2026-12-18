import {readFileSync, writeFileSync} from "node:fs";
import {validateRun} from "./validate-run.mjs";
const [referenceDir, candidateDir, output] = process.argv.slice(2);
function read(directory) {
    const run=JSON.parse(readFileSync(directory+"/results.json","utf8"));
    validateRun(JSON.parse(readFileSync(directory+"/status.json","utf8")),run);
    return run;
}
const reference=read(referenceDir), candidate=read(candidateDir);
const report={reference:referenceDir,candidate:candidateDir,environment:candidate.environment,scenarios:[]};
for (const before of reference.results) {
    const after=candidate.results.find(s=>s.id===before.id);
    if (!after) { report.scenarios.push({id:before.id,status:"UNVERIFIED",reason:"missing candidate"});continue; }
    const differences=[];
    for(const checkpoint of before.checkpoints) {
        const observed=after.checkpoints.find(c=>c.name===checkpoint.name);
        for(const field of ["text","selection","composing"]) {
            if(JSON.stringify(checkpoint.editor[field])!==JSON.stringify(observed?.editor[field]))
                differences.push({checkpoint:checkpoint.name,field,original:checkpoint.editor[field],own:observed?.editor[field]});
        }
    }
    const arrows=scenario=>scenario.operations.filter(o=>o.operation==="sendKeyEvent"&&o.arguments[0]===0&&[21,22].includes(o.arguments[1])).map(o=>({time:o.uptimeMs,key:o.arguments[1]}));
    const timing=scenario=>scenario.events.filter(e=>e.action===0).map(down=>{
        const up=scenario.events.find(e=>e.downTime===down.downTime&&[1,3].includes(e.action));
        return {down:down.eventTime,duration:up?up.eventTime-down.eventTime:null};
    });
    report.scenarios.push({id:before.id,status:differences.length?"UNVERIFIED":"FIXED",
        note:"Observable editor checkpoints only; full equivalence is not inferred",differences,
        originalArrows:arrows(before),ownArrows:arrows(after),
        originalTiming:timing(before),ownTiming:timing(after),
        ownTrackpadTrace:after.inputTrace?.filter(e=>e.boundary.startsWith("trackpad."))});
}
report.matched=report.scenarios.filter(s=>s.differences?.length===0).length;
report.total=report.scenarios.length;
if(output)writeFileSync(output,JSON.stringify(report,null,2)+"\n");
console.log(JSON.stringify({matched:report.matched,total:report.total,differences:report.scenarios.filter(s=>s.differences?.length).map(s=>({id:s.id,differences:s.differences}))},null,2));
