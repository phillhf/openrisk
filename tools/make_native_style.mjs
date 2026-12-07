// Erzeugt android/app/src/main/assets/style-basemap.json aus der Protomaps-Basemap-Bibliothek der Weboberfläche.
// Aufruf: node tools/make_native_style.mjs   (nach tools/fetch_assets.py)
import { copyFileSync, writeFileSync, unlinkSync } from 'node:fs';
copyFileSync('web/vendor/basemaps/index.js', 'tools/_basemaps_tmp.mjs');
const { layers, namedFlavor } = await import('./_basemaps_tmp.mjs');
unlinkSync('tools/_basemaps_tmp.mjs');
const style = {
  version: 8, name: 'openrisk-basemap',
  glyphs: 'asset://fonts/{fontstack}/{range}.pbf', sprite: 'asset://sprites/dark',
  sources: { basemap: { type: 'vector', url: 'pmtiles://PLATZHALTER', attribution: '© OpenStreetMap · Protomaps' } },
  layers: layers('basemap', namedFlavor('dark'), { lang: 'de' }),
};
writeFileSync('android/app/src/main/assets/style-basemap.json', JSON.stringify(style));
console.log('Ebenen:', style.layers.length);
