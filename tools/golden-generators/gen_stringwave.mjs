// run: node gen_stringwave.mjs <ref/src/lib/searchFx.ts> <out.tsv>  (the sim lines of the original, unchanged)
import fs from 'fs';
const src = fs.readFileSync(process.argv[2], 'utf8');
const cut = (a, b) => src.slice(src.indexOf(a), src.indexOf(b));
const code = cut('const N=460', 'function resize') + cut('function pluck', 'const soft');
const run = new Function('w0', 'reduce', 'kick', code.replace('let W=0', 'let W=w0') + 'return {pluck,step,Y,V}');
const rows = [];
for (const [W, x, amp, spread, frames, dt] of [[336,100,-5.2,7,1,1],[336,168,-3.4,10,12,1],[366,60,-2.6,3.5,30,1.5],[320,0,-1.1,3.5,7,3],[400,999,-5.2,7,60,0.5]]) {
  const s = run(W, false, () => {});
  s.pluck(x, amp, spread);
  for (let i = 0; i < frames; i++) s.step(dt);
  rows.push([W, x, amp, spread, frames, dt, ...[1,50,115,230,345,458].map(i => s.Y[i])].join('\t'));
}
fs.writeFileSync(process.argv[3], rows.join('\n') + '\n');
