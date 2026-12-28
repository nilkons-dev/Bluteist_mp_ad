import * as M from "./match_g.mjs";
import fs from "node:fs";
const { searches } = JSON.parse(fs.readFileSync("../app/tests/fixtures/match/yt-songs.json", "utf8"));
const titles = ["Yellow","Bohemian Rhapsody - Remastered 2011","Clarity (feat. Foxes)","Kesariya (From \"Brahmastra\")","Samajavaragamana (cover)","Srivalli","Rowdy Baby","Song [Telugu]","Song (Hindi Version)","Lo-Fi Flip (Slowed + Reverb)","Ｆｕｌｌ　Ｗｉｄｔｈ","Urike Urike - Chill Lofi","Naatu Naatu (Telugu)","君の名は","Despacito ft. Daddy Yankee","Song - Live at X","Track 8D audio","  spaced   out  ","(only brackets)","Mashup 2020","Ünïcödé Tïtle","Song 𝒎𝒂𝒕𝒉 x"];
const artists = ["Coldplay","Queen","Zedd, Foxes","Pritam, Arijit Singh","Sid Sriram & Thaman S","A. R. Rahman","Dhanush x Yuvan","Luis Fonsi feat. Daddy Yankee","Mehdi Hassan - Topic","","Curry","a with b","X vs. Y","Ａｒｉｊｉｔ"];
const durs=[0,224,225,266,282,300,40,1000];
const langs=["","telugu","hindi","tamil"];
const targets=[];
for(const t of titles)for(const a of artists.slice(0,9))targets.push({title:t,artist:a,duration:durs[(t.length+a.length)%durs.length],...(t.length%3==0?{album:"Album "+t.slice(0,4)}:{})});
const cand=(q)=>searches[q];
const out={normalize:[],keys:[],sim:[],ver:[],words:[],artists:[],lang:[],queries:[],videoQ:[],best:[],score:[],vbest:[],vscore:[],pick:[]};
const strs=[...titles,...artists,"Foo (Official Video)","Foo [Lyrics] - official audio","Foo feat. Bar","Foo (Remix) [HD]","Foo - From Bar","Foo (Live) feat. X","Kelvin K ſ","İstanbul","ΣΑΣ","  "];
for(const s of strs)out.normalize.push([s,M.normalizeTitle(s)]);
for(const a of artists)out.keys.push([a,M.artistKey(a),M.recordingKey("Title X",a)]);
for(const a of strs)for(const b of strs.slice(0,12))out.sim.push([a,b,M.similarity(a,b)]);
for(const s of strs){out.ver.push([s,M.versionMarks(s)]);out.words.push([s,M.titleWords(s)]);out.lang.push([s,M.languageOf(s)]);}
for(const a of artists)out.artists.push([a,M.artistNames(a)]);
for(const t of targets){out.queries.push([t,M.searchQueries(t)]);out.videoQ.push([t,M.videoSearchQueries(t)]);}
const keysq=Object.keys(searches);
const derived=[];
for(const q of keysq)for(const r of searches[q].slice(0,4)){
 derived.push({title:r.title,artist:r.artist,duration:r.duration,album:r.album});
 derived.push({title:r.title+" (feat. Z)",artist:(r.artist||"")+", Z",duration:(r.duration||0)+4});
 derived.push({title:r.title,artist:r.artist,duration:(r.duration||0)+20});
 derived.push({title:r.title+" - Live",artist:r.artist});
 derived.push({title:r.title.toUpperCase(),artist:"Someone Else"});
}
const all=[...derived,...targets.filter((_,i)=>i%13==0)];
out.best=[];out.vbest=[];out.score=[];out.vscore=[];
for(const q of keysq){const rows=searches[q];
 for(let ti=0;ti<all.length;ti++){ if(ti%3!=q.length%3&&ti>=derived.length)continue;
  const t=all[ti];
  for(const p of (ti%4==0?langs:[""])){
   out.best.push([q,t,p,M.bestMatch(t,rows,p)]);
   out.vbest.push([q,t,p,M.bestVideoMatch(t,rows,p)]);
  }
  if(ti%5==0)for(const r of rows.slice(0,3)){out.score.push([r,t,"",M.matchScore(t,r,"")]);out.vscore.push([r,t,"",M.videoMatchScore(t,r,"")]);}
 }
}
// radio picks
const mk=(id,title,artist,dur,vt,aid)=>({id,title,artist,duration:dur,thumb:"t",...(vt?{videoType:vt}:{}),...(aid?{artistId:aid}:{})});
const pool=[];let n=0;
for(const t of ["Song","Song (Official Video)","Song (Remix)","Other","Other [Lyrics]","Third feat. X","Live At Y (Live)","Short","Long"])for(const a of ["Coldplay","Queen, Brian","Zedd x Foxes","Coldplay & X"])for(const vt of ["song","video","upload","episode",undefined])pool.push(mk("id"+(n++),t,a,[30,70,200,300,901,0][n%6],vt,n%5==0?"UC"+a.length:undefined));
for(const limit of [1,3,5,10,50])for(const seed of [undefined,"coldplay","queen"])for(const ex of [[],["id1","id2","id10"]]){
 const opts={excludeIds:ex,excludeKeys:limit==5?["song|coldplay"]:[],seedArtist:seed,limit};
 const inp=pool.filter((_,i)=>limit>10||i%(limit+1)!=3);
 out.pick.push([inp,opts,M.pickSuggestions(inp,{...opts,excludeIds:new Set(opts.excludeIds),excludeKeys:new Set(opts.excludeKeys)})]);
}
fs.writeFileSync("matching.json",JSON.stringify(out));
console.log(Object.fromEntries(Object.entries(out).map(([k,v])=>[k,v.length])), out.best.filter(x=>x[3]).length, out.vbest.filter(x=>x[3]).length, out.pick.filter(x=>x[2].length).length);
