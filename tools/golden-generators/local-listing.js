// Logic copied from views/LocalMusicView.tsx (it lives inside the component, so it cannot be imported).
// usage: node local-listing.js > app/src/test/resources/locallist_golden.tsv
const S = [["1","Zebra","Bob","Road",null],["2","apple","alice","Road","a"],["3","Mango","alice","Sea","b"],["4","Apple Pie","Bob","Road","c"],["5","kite","Cara","",null],["6","Road Home","alice","Road",null]]
  .map(([id,title,artist,album,art]) => ({ id, title, artist, album, art }));
function list(q, al, ar, sort) {
  let out = S; const needle = q.trim().toLowerCase();
  if (needle) out = out.filter(t => t.title.toLowerCase().includes(needle) || t.artist.toLowerCase().includes(needle) || (t.album ?? "").toLowerCase().includes(needle));
  if (al) out = out.filter(t => t.album === al);
  if (ar) out = out.filter(t => t.artist === ar);
  const s = [...out];
  if (sort === "title") s.sort((a,b) => a.title.localeCompare(b.title));
  if (sort === "artist") s.sort((a,b) => a.artist.localeCompare(b.artist) || a.title.localeCompare(b.title));
  return s.map(t => t.id).join(",");
}
for (const [q,al,ar] of [["","",""],["  ROAD ","",""],["alice","",""],["","Road",""],["","","Bob"],["apple","Road","Bob"],["none","",""]])
  for (const sort of ["title","artist"]) console.log(["list",q,al,ar,sort,list(q,al,ar,sort)].join("\t"));
const albums = new Map(), artists = new Map();
for (const t of S) {
  const k = `${t.album}|${t.artist}`; const c = albums.get(k) ?? { name: t.album, artist: t.artist, count: 0, art: t.art };
  c.count++; if (!c.art && t.art) c.art = t.art; albums.set(k, c);
  const d = artists.get(t.artist) ?? { name: t.artist, count: 0, art: t.art };
  d.count++; if (!d.art && t.art) d.art = t.art; artists.set(t.artist, d);
}
const byName = (a,b) => a.name.localeCompare(b.name);
console.log(["albums",[...albums.values()].sort(byName).map(a => `${a.name}/${a.artist}/${a.count}/${a.art ?? "-"}`).join(";")].join("\t"));
console.log(["artists",[...artists.values()].sort(byName).map(a => `${a.name}/${a.count}/${a.art ?? "-"}`).join(";")].join("\t"));
for (const f of [[],[["WMA",1]],[["WMA",2],["ALAC",1]],[["WMA",1],["ALAC",1],["APE",3]]]) {
  const n = f.reduce((s,x) => s + x[1], 0), names = f.map(x => x[0]);
  const l = names.length > 1 ? `${names.slice(0,-1).join(", ")} or ${names[names.length-1]}` : names[0];
  console.log(["left", f.map(x => x.join(":")).join(","), n ? `${n} file${n === 1 ? "" : "s"} left out: Blutheist can't play ${l} files.` : "-"].join("\t"));
}
