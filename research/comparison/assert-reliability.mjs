import {readFileSync} from "node:fs";
import {validateRun} from "./validate-run.mjs";
const [directory, mode, filter = ""] = process.argv.slice(2);
if (!["language", "dictionary"].includes(mode)) throw Error("Choose language or dictionary assertions");
const run=JSON.parse(readFileSync(directory+"/results.json","utf8"));
validateRun(JSON.parse(readFileSync(directory+"/status.json","utf8")),run);
const failures=[];
let checks=0;
function expect(ok,message){checks++;if(!ok) failures.push(message);}
function probe(scenario,name,index) {
    return scenario.checkpoints.find(c=>c.name===name)?.dictionaryProbes?.find(p=>p.values[0]===index)?.values;
}
const selected=run.results.filter(s=>!filter||s.id.includes(filter));
for(const scenario of selected) {
    const trace=scenario.inputTrace??[];
    if(mode==="language"&&scenario.id.startsWith("language-rapid-")) {
        const requested=scenario.definition.actions.find(a=>a.type==="rapidLanguages").count;
        const ups=trace.filter(e=>e.boundary==="language.touch"&&e.values[0]===1);
        // Task05C creates a fresh owner for each new/restarted editor before any language UP.
        // Count user-triggered transitions only; late system echoes after that UP still count.
        const completed=trace.filter(e=>e.boundary==="session.switch.end"&&e.uptimeMs>=ups[0]?.uptimeMs);
        expect(ups.length===requested,scenario.id+": language UP count");
        expect(completed.length===requested,scenario.id+": transition count");
        const last=completed.at(-1);
        const subsequent=trace.filter(e=>e.boundary==="session.event"&&e.uptimeMs>=last?.uptimeMs);
        expect(subsequent.length>0&&subsequent.every(e=>e.values[0]===last.values[0]&&e.values[1]===0),
            scenario.id+": stale or wrong language owner");
    }
    if(mode==="dictionary") {
        if(scenario.id==="dictionary-learn-en") {
            for(const name of ["afterCandidate","restoredEnglish","reopened"]) {
                const p=probe(scenario,name,0);
                expect(p?.[1]===1&&p?.[4]===1,scenario.id+"/"+name+": exact-case word not persisted/recognized");
            }
            expect(probe(scenario,"russianIndependent",0)?.[1]===0,scenario.id+": EN leaked to RU");
        }
        if(scenario.id==="dictionary-process-restored") {
            const p=probe(scenario,"restored",0);
            expect(p?.[1]===1&&p?.[4]===1,scenario.id+": word missing after process restart");
        }
        if (scenario.id.startsWith("gesture-accept-ru-")) {
            const settings = scenario.definition.actions.find(action =>
                action.type === "settings" && action.manualWordAdds !== undefined);
            const manual = settings.manualWordAdds;
            const entered = scenario.checkpoints.find(point => point.name === "entered").editor.text;
            const afterSpace = scenario.checkpoints.find(point => point.name === "afterSpace");
            const firstUp = scenario.checkpoints.find(point => point.name === "firstUp");
            const secondUp = scenario.checkpoints.find(point => point.name === "secondUp");
            expect(scenario.persistedSettings.includes("manualWordAdds=" + manual) &&
                scenario.persistedSettings.includes("wordLearning=" + settings.wordLearning),
                scenario.id + ": requested dictionary settings were not applied");
            expect(afterSpace.editor.text.trim() !== entered && firstUp.editor.text === entered + " " &&
                secondUp.editor.text === firstUp.editor.text, scenario.id + ": entered variant was not accepted");
            expect(probe(scenario, "firstUp", 2)?.[1] === 0, scenario.id + ": saved before explicit acceptance");
            expect(probe(scenario, "secondUp", 2)?.[1] === Number(manual),
                scenario.id + ": native ADD persistence differs from manual-add setting");
            const reopened = probe(scenario, "afterReopen", 2);
            expect(reopened?.[1] === Number(manual) && reopened?.[2] === Number(manual) &&
                reopened?.[4] === Number(manual), scenario.id + ": native recognition after reopening");
            if (manual) {
                const adds = trace.filter(event => event.boundary === "dictionary.notification" &&
                    event.values[0] === 0 && event.uptimeMs > firstUp.uptimeMs &&
                    event.uptimeMs <= secondUp.uptimeMs);
                expect(adds.length === 1, scenario.id + ": expected a single ADD at the second UP");
            }
        }
        if(scenario.id==="dictionary-learn-ru") {
            const p=probe(scenario,"afterCandidate",2), restored=probe(scenario,"russianRestored",2);
            expect(p?.[1]===1&&p?.[4]===1&&restored?.[1]===1&&restored?.[4]===1,scenario.id+": RU restore/recognition");
            expect(probe(scenario,"englishIndependent",2)?.[1]===0,scenario.id+": RU leaked to EN");
        }
        if(["dictionary-password","dictionary-noLearning"].includes(scenario.id)) {
            expect(scenario.checkpoints.every(c=>c.dictionaryProbes?.find(p=>p.values[0]===3)?.values[1]===0),
                scenario.id+": private word persisted");
            expect(!trace.some(e=>e.boundary==="dictionary.hostEvent"&&e.values[0]===0),scenario.id+": private host ADD");
        }
        if(scenario.id==="dictionary-remove-en") {
            for(const name of ["removed","recreated"]) {
                const p=probe(scenario,name,0);
                expect(p?.[1]===0&&p?.[4]===0,scenario.id+"/"+name+": removal not applied");
            }
        }
    }
}
if (!checks) throw Error("No targeted assertions selected");
if(failures.length)throw Error(failures.join("; "));
console.log(mode+": "+selected.length+" completed scenarios satisfied targeted assertions; ranking/equivalence not inferred.");
