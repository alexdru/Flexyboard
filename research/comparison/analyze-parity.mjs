// Numeric timing summaries of synthetic fixtures; no equivalence claim.
import {readFileSync} from "node:fs";
const stats = values => {
    const a = values.filter(Number.isFinite).sort((a,b)=>a-b);
    const q = p => a.length ? a[Math.ceil((a.length-1)*p)] : null;
    return {n:a.length,min:a[0]??null,p50:q(.5),p95:q(.95),max:a.at(-1)??null};
};
const names = ["DOWN","TAP","DRAG","HOLD","LONG_HOLD","REPEAT","LEFT","RIGHT","DOWN_SWIPE","UP_SWIPE","DOUBLE_TAP","MOVE","UP","DRAG_HOLD"];
const output = [];
for (const path of process.argv.slice(2)) {
    const run = JSON.parse(readFileSync(path,"utf8"));
    const holds = [], gestures = [], punctuation = [];
    for (const s of run.results) {
        const trace = s.inputTrace ?? [];
        const first = s.events.find(e=>e.action===0);
        const end = s.events.find(e=>e.action===1||e.action===3);
        const last = s.checkpoints.at(-1).editor;
        if (s.id.startsWith("parity-delete") && first && end) {
            const cutoff = s.checkpoints.find(c=>c.name==="released")?.uptimeMs ?? Infinity;
            const deletes = s.operations.filter(o=>o.uptimeMs>=first.eventTime && o.uptimeMs<=cutoff &&
                ((o.operation==="setComposingText" && o.arguments[0]==="" &&
                    o.stateBefore.composing[1]>o.stateBefore.composing[0]) ||
                 (o.operation==="deleteSurroundingText" && o.arguments[0]>0)));
            const t = deletes.map(o=>o.uptimeMs);
            const intervals = t.slice(1).map((v,i)=>v-t[i]);
            holds.push({id:s.id,plannedMs:s.definition.actions[0].duration,
                actualMs:end.eventTime-first.eventTime,firstDeleteMs:t.length?t[0]-first.eventTime:null,
                intervalsMs:intervals,count:t.length,lastDeleteVsUpMs:t.length?t.at(-1)-end.eventTime:null,
                beforeUp:t.filter(v=>v<end.eventTime).length,
                released:s.checkpoints.find(c=>c.name==="released")?.editor,final:last,
                timerFirings:trace.filter(e=>e.boundary==="timer.fire").map(e=>({ms:e.uptimeMs-first.eventTime,kind:e.values[0]})),
                nativeTapMs:trace.filter(e=>e.boundary==="native.sendTap.begin").map(e=>e.uptimeMs-first.eventTime),
                receivedUp:trace.find(e=>e.boundary==="touch.received" && [1,3].includes(e.values[0]))});
        }
        if (/parity-(left|threshold|space)/.test(s.id)) {
            gestures.push({id:s.id,actualDurationMs:end&&first?end.eventTime-first.eventTime:null,
                final:last,checkpoints:s.checkpoints.map(c=>({name:c.name,editor:c.editor})),
                route:trace.filter(e=>/router.dispatch|router.result|native.onSwipe.result|router.fallback|detector.fling|native.backspace|timer.fire/.test(e.boundary))
                    .map(e=>({ms:e.uptimeMs-(first?.eventTime??0),boundary:e.boundary,values:e.values,
                        ...(e.boundary==="router.dispatch"?{classification:names[e.values[0]]}:{})}))});
        }
        if (s.id.startsWith("parity-punct")) punctuation.push({id:s.id,checkpoints:s.checkpoints.map(c=>({name:c.name,editor:c.editor}))});
    }
    const groups = [...new Set(holds.map(h=>h.plannedMs))].map(duration=>{
        const rows=holds.filter(h=>h.plannedMs===duration&&!/cancel|hide/.test(h.id));
        return {plannedMs:duration,runs:rows.length,actualMs:stats(rows.map(h=>h.actualMs)),
            firstDeleteMs:stats(rows.map(h=>h.firstDeleteMs).filter(v=>v!==null)),
            preUpDeletionIntervalsMs:stats(rows.flatMap(h=>h.intervalsMs.slice(0, Math.max(0, h.beforeUp - 1)))),
            counts:rows.map(h=>h.count),lastDeleteVsUpMs:stats(rows.map(h=>h.lastDeleteVsUpMs).filter(v=>v!==null))};
    });
    const injection=run.results.flatMap(s=>s.events).filter(e=>e.eventTime!==undefined);
    const latencies=run.results.flatMap(s=>(s.inputTrace??[]).filter(e=>e.boundary==="touch.received").map(e=>e.uptimeMs-e.values[1]));
    output.push({path,environment:run.environment,scenarioCount:run.results.length,
        injectionScheduleDelayMs:stats(injection.map(e=>e.eventTime-e.scheduledTime)),
        injectionCallMs:stats(injection.map(e=>e.injectionEnd-e.injectionBegin)),
        flexyboardReceiptDelayMs:stats(latencies),holdGroups:groups,holds,gestures,punctuation});
}
console.log(JSON.stringify({schema:1,note:"IC timings include framework/IPC; original receiver/native timestamps are not observed. No dictionary reset or full equivalence claim.",runs:output},null,2));
