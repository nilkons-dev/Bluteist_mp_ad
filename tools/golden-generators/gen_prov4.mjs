import * as L from "./lyrics_g2.mjs";
import fs from "node:fs";
const qs=[{title:"Song",artist:"Band",duration:200},{title:"벚꽃 엔딩",artist:"Busker Busker",duration:0},{title:"Despacito",artist:"Luis Fonsi",duration:229},{title:"Song (Live)",artist:"Band",duration:180}];
const lrcs=[
"[00:00.50]Song - Band\n[00:01.00]作曲：X\n[00:05.00]hello\n[00:10.00]world\n[03:00.00]Lyrics by: someone",
"[00:00.50]Other - Someone\n[00:05.00]hello\n[00:10.00]world",
"[00:00.50]Band - Song\n[00:05.00]hello",
"[00:05.00]hello\n[00:10.00]world",
"[00:05.00]hello\n[04:10.00]world",
"[00:05.00]hello\n[03:21.00]",
"[00:03.00]Song - Band\n[00:05.00]hello",
"[00:00.00]\n[00:01.00]Song - Band\n[00:05.00]a: b\n[00:06.00]line\n[00:07.00]Composer：C",
"plain text only\nsecond",
'{"lyrics":"[00:00.10]Despacito - Luis Fonsi\\n[00:04.00]si"}',
'{"error":"API key required"}',
"",
"[00:01.00]Song (Live) - Band\n[00:04.00]x",
"[00:01.00]Song - Band\n[00:04.00]x\n[00:08.00]Produced by: y\n[00:09.00]",
];
const out=[];
for(const q of qs)for(const body of lrcs){
 let r;
 try{
  const parsed=L.parseProviderAny(body);
  if(!parsed) r=null;
  else if("plain" in parsed) r={plain:parsed.plain};
  else if(L.openingNameFits(parsed,q)===false) r=null;
  else if(q.duration>0&&parsed.some(l=>l.text.trim()&&l.time>q.duration+3)) r=null;
  else r={lines:L.withoutOpening(parsed)};
 }catch(e){r="THROW";}
 out.push({q,body,r});
}
fs.writeFileSync("providers4.json",JSON.stringify(out));
console.log(out.length, out.filter(o=>o.r===null).length, out.filter(o=>o.r==="THROW").length);
