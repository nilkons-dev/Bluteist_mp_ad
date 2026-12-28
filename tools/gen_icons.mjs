// The original app's launcher icons (scripts/android/patch-android.mjs, icons block).
// usage: node gen_icons.mjs <original source root> <app/src/main>   (needs @resvg/resvg-js)
import { mkdirSync, readFileSync, writeFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { Resvg } from "@resvg/resvg-js";
const [root, main] = process.argv.slice(2);
const read = (p) => readFileSync(p, "utf-8");
const write = (p, s) => { mkdirSync(dirname(p), { recursive: true }); writeFileSync(p, s); };
{
  const svgPath = join(root, "src/assets/brand/blutheist-icon.svg");
  const svg = read(svgPath);
  const render = (size) =>
    new Resvg(svg, { fitTo: { mode: "width", value: size }, background: "rgba(0,0,0,0)", font: { loadSystemFonts: false } }).render().asPng();

  const dens = { mdpi: 48, hdpi: 72, xhdpi: 96, xxhdpi: 144, xxxhdpi: 192 };
  for (const [d, px] of Object.entries(dens)) {
    const dir = join(main, "res", `mipmap-${d}`);
    mkdirSync(dir, { recursive: true });
    const png = render(px);
    writeFileSync(join(dir, "ic_launcher.png"), png);
    writeFileSync(join(dir, "ic_launcher_round.png"), png);
    // Adaptive icon foreground: 108dp canvas, artwork inside the central 66% safe zone.
    const canvas = Math.round((px / 48) * 108);
    const inner = Math.round(canvas * 0.62);
    const innerB64 = Buffer.from(render(inner)).toString("base64");
    const off = Math.round((canvas - inner) / 2);
    const fg = `<svg xmlns="http://www.w3.org/2000/svg" xmlns:xlink="http://www.w3.org/1999/xlink" width="${canvas}" height="${canvas}" viewBox="0 0 ${canvas} ${canvas}"><image x="${off}" y="${off}" width="${inner}" height="${inner}" xlink:href="data:image/png;base64,${innerB64}"/></svg>`;
    writeFileSync(join(dir, "ic_launcher_foreground.png"), new Resvg(fg, { background: "rgba(0,0,0,0)" }).render().asPng());
  }
  write(
    join(main, "res", "mipmap-anydpi-v26", "ic_launcher.xml"),
    `<?xml version="1.0" encoding="utf-8"?>
<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
    <background android:drawable="@color/ic_launcher_background"/>
    <foreground android:drawable="@mipmap/ic_launcher_foreground"/>
</adaptive-icon>
`
  );
  write(
    join(main, "res", "mipmap-anydpi-v26", "ic_launcher_round.xml"),
    `<?xml version="1.0" encoding="utf-8"?>
<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
    <background android:drawable="@color/ic_launcher_background"/>
    <foreground android:drawable="@mipmap/ic_launcher_foreground"/>
</adaptive-icon>
`
  );
  write(
    join(main, "res", "values", "ic_launcher_background.xml"),
    `<?xml version="1.0" encoding="utf-8"?>
<resources>
    <color name="ic_launcher_background">#0B0B10</color>
</resources>
`
  );
}
