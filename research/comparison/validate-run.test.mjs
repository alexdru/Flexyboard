import {test} from "node:test";
import {strict as assert} from "node:assert";
import {validateRun} from "./validate-run.mjs";
const complete = {complete:true,scenarioCount:1};
const run = () => ({environment:{editorPid:1},results:[{id:"synthetic",
    checkpoints:[{name:"final"}],events:[{injected:true}],imePid:2,inputTrace:[{}]}]});
test("accepts a complete observed run without asserting equivalence",()=>assert.doesNotThrow(()=>validateRun(complete,run())));
test("rejects partial results even if am instrument and adb pull succeeded",()=>{
    assert.throws(()=>validateRun({complete:false,scenarioCount:1,failedScenario:"next"},run()),/Incomplete/);
});
test("rejects empty, truncated or missing-checkpoint results",()=>{
    assert.throws(()=>validateRun({complete:true,scenarioCount:0},{results:[]}),/count/);
    assert.throws(()=>validateRun({complete:true,scenarioCount:2},run()),/count/);
    const r=run();r.results[0].checkpoints=[];assert.throws(()=>validateRun(complete,r),/checkpoint/);
});
test("rejects unapplied native constructor overrides",()=>{
    const r=run();r.environment.legacyLayoutOverride=false;
    assert.throws(()=>validateRun(complete,r),/constructor/);
    r.results[0].inputTrace=[{boundary:"native.options",values:[0]}];
    assert.doesNotThrow(()=>validateRun(complete,r));
});
test("rejects rejected events or same-process timing comparisons",()=>{
    const r=run();r.results[0].events[0].injected=false;assert.throws(()=>validateRun(complete,r),/injection/);
    const s=run();s.results[0].imePid=1;assert.throws(()=>validateRun(complete,s),/IPC/);
});
