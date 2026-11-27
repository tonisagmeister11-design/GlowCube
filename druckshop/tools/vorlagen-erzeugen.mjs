// Erzeugt die 20 Start-Vorlagen als STL-Dateien (Masse in mm, Z nach oben).
// Aufruf:  cd druckshop/tools && npm i && node vorlagen-erzeugen.mjs
// Eigene Vorlagen: einfach STL/3MF/OBJ nach public/vorlagen/ legen und in vorlagen.json eintragen.
import * as THREE from 'three';
import { STLExporter } from 'three/examples/jsm/exporters/STLExporter.js';
import { mergeVertices } from 'three/examples/jsm/utils/BufferGeometryUtils.js';
import fs from 'node:fs';
import path from 'node:path';

const OUT = path.resolve(import.meta.dirname, '../public/vorlagen');
const V = (x, y) => new THREE.Vector2(x, y);

// Rotationskörper aus einem Profil (r, h), Start und Ende auf der Achse => geschlossen
function lathe(profile, seg = 96) {
  return new THREE.LatheGeometry(profile.map(([r, h]) => V(r, h)), seg);
}
// Becher/Vase mit Wandstärke: Aussenkontur von unten nach oben, Innenkontur wird abgeleitet
function hohl(outer, wand, boden, seg = 96) {
  const top = outer[outer.length - 1][1];
  const pts = [[0, 0], ...outer];
  const inner = outer.filter(([, h]) => h >= boden).map(([r, h]) => [Math.max(r - wand, 0.5), h]).reverse();
  inner[0] = [inner[0][0], top];
  pts.push(...inner, [0, boden]);
  return lathe(pts, seg);
}
function extrude(shape, tiefe, opts = {}) {
  return new THREE.ExtrudeGeometry(shape, { depth: tiefe, bevelEnabled: false, curveSegments: 32, ...opts });
}
function stern(n, ra, ri, loch) {
  const s = new THREE.Shape();
  for (let i = 0; i <= n * 2; i++) {
    const a = (i / (n * 2)) * Math.PI * 2 + Math.PI / 2, r = i % 2 ? ri : ra;
    i ? s.lineTo(Math.cos(a) * r, Math.sin(a) * r) : s.moveTo(Math.cos(a) * r, Math.sin(a) * r);
  }
  if (loch) s.holes.push(new THREE.Path().absarc(loch[0], loch[1], loch[2], 0, Math.PI * 2, true));
  return s;
}
function rundrechteck(w, h, r) {
  const s = new THREE.Shape(), x = -w / 2, y = -h / 2;
  s.moveTo(x + r, y); s.lineTo(x + w - r, y); s.quadraticCurveTo(x + w, y, x + w, y + r);
  s.lineTo(x + w, y + h - r); s.quadraticCurveTo(x + w, y + h, x + w - r, y + h);
  s.lineTo(x + r, y + h); s.quadraticCurveTo(x, y + h, x, y + h - r);
  s.lineTo(x, y + r); s.quadraticCurveTo(x, y, x + r, y);
  return s;
}
function zahnrad(z, m, dicke, bohrung) {
  const rp = (z * m) / 2, ra = rp + m, rf = rp - 1.25 * m, s = new THREE.Shape();
  const N = z * 4;
  for (let i = 0; i <= N; i++) {
    const a = (i / N) * Math.PI * 2, k = i % 4, r = k === 1 || k === 2 ? ra : rf;
    const off = k === 1 ? 0.12 : k === 2 ? -0.12 : 0, aa = a + off * (Math.PI * 2 / z) * 0.5;
    i ? s.lineTo(Math.cos(aa) * r, Math.sin(aa) * r) : s.moveTo(Math.cos(aa) * r, Math.sin(aa) * r);
  }
  s.holes.push(new THREE.Path().absarc(0, 0, bohrung, 0, Math.PI * 2, true));
  return extrude(s, dicke, { curveSegments: 24 });
}

const vorlagen = [
  ['kalibrierwuerfel', 'Kalibrierwürfel', 'Der Klassiker: 20 mm Würfel zum Testen.', () => new THREE.BoxGeometry(20, 20, 20).rotateX(-Math.PI / 2)],
  ['vase-welle', 'Vase „Welle“', 'Schlanke Vase mit geschwungener Silhouette, 160 mm hoch.', () =>
    hohl(Array.from({ length: 33 }, (_, i) => { const h = i * 5; return [32 + 12 * Math.sin(h / 28) - h * 0.06, h]; }), 2, 2.4)],
  ['blumentopf', 'Blumentopf', 'Konischer Topf für Kräuter und Sukkulenten, Ø 100 mm.', () =>
    hohl([[40, 0], [42, 3], [50, 85], [53, 88], [53, 95]], 2.4, 3)],
  ['stifthalter', 'Stifthalter Hexagon', 'Sechseckiger Stiftebecher für den Schreibtisch.', () =>
    hohl([[38, 0], [38, 100]], 2.5, 3, 6)],
  ['schale', 'Obstschale', 'Flache, runde Schale, Ø 180 mm.', () =>
    hohl(Array.from({ length: 21 }, (_, i) => { const t = i / 20; return [40 + 50 * Math.sin(t * Math.PI / 2), t * 55]; }), 2.4, 2.4, 128)],
  ['untersetzer', 'Untersetzer', 'Runder Untersetzer mit Rand, Ø 95 mm.', () =>
    lathe([[0, 0], [47.5, 0], [47.5, 5], [45.5, 5], [45.5, 2.5], [0, 2.5]], 96)],
  ['teelicht', 'Teelichthalter', 'Hält ein Standard-Teelicht (Ø 39 mm).', () =>
    lathe([[0, 0], [30, 0], [32, 4], [26, 30], [20.2, 30], [20.2, 14], [0, 14]], 96)],
  ['bauer', 'Schachfigur Bauer', 'Bauer im klassischen Staunton-Stil, 50 mm.', () =>
    lathe([[0, 0], [14, 0], [14, 3], [12, 5], [12, 7], [9, 9], [6, 20], [5, 30], [9, 32], [9, 34], [5, 36],
      ...Array.from({ length: 13 }, (_, i) => { const a = -Math.PI / 2 + (i / 12) * Math.PI; return [Math.max(Math.cos(a) * 8, 0), 44 + Math.sin(a) * 8]; })], 64)],
  ['christbaumkugel', 'Christbaumkugel', 'Kugel Ø 70 mm mit Aufhängeöse.', () =>
    lathe([...Array.from({ length: 25 }, (_, i) => { const a = -Math.PI / 2 + (i / 24) * Math.PI * 0.94; return [Math.cos(a) * 35, 35 + Math.sin(a) * 35]; }),
      [7, 70], [7, 76], [0, 76]], 96)],
  ['zahnrad', 'Zahnrad 24 Z', 'Stirnrad, Modul 2, 24 Zähne, Bohrung 8 mm.', () => flach(zahnrad(24, 2, 8, 4))],
  ['stern-anhaenger', 'Schlüsselanhänger Stern', 'Stern mit Loch für den Schlüsselring.', () =>
    flach(extrude(stern(5, 25, 11, [0, 17, 2.5]), 4))],
  ['herz-anhaenger', 'Herz-Anhänger', 'Herz, 40 mm, mit Öse.', () => {
    const s = new THREE.Shape();
    s.moveTo(0, -18); s.bezierCurveTo(-6, -12, -22, -4, -20, 6); s.bezierCurveTo(-18, 16, -4, 18, 0, 9);
    s.bezierCurveTo(4, 18, 18, 16, 20, 6); s.bezierCurveTo(22, -4, 6, -12, 0, -18);
    s.holes.push(new THREE.Path().absarc(-9, 6, 2.5, 0, Math.PI * 2, true));
    return flach(extrude(s, 4));
  }],
  ['handystaender', 'Handyständer', 'Stabiler Ständer, passt für alle Smartphones.', () => {
    const s = new THREE.Shape();
    s.moveTo(0, 0); s.lineTo(80, 0); s.lineTo(80, 6); s.lineTo(30, 6); s.lineTo(30, 18); s.lineTo(24, 18);
    s.lineTo(24, 8); s.lineTo(14, 8); s.lineTo(52, 95); s.lineTo(46, 98); s.lineTo(6, 8); s.lineTo(0, 6);
    return extrude(s, 70).rotateY(Math.PI / 2);
  }],
  ['kabelclip', 'Kabelclip (5er)', 'Fünf Clips zum Aufkleben für Ladekabel.', () => {
    const geos = [];
    for (let i = 0; i < 5; i++) {
      const s = rundrechteck(16, 14, 3);
      s.holes.push(new THREE.Path().absarc(0, 1.5, 3.2, 0, Math.PI * 2, true));
      geos.push(extrude(s, 10).translate(i * 20 - 40, 0, 0));
    }
    return flach(merge(geos));
  }],
  ['wandhaken', 'Wandhaken', 'Haken für Jacken oder Taschen, zum Anschrauben.', () => {
    const s = new THREE.Shape();
    s.moveTo(0, 0); s.lineTo(6, 0); s.lineTo(6, 50); s.quadraticCurveTo(6, 56, 12, 56);
    s.lineTo(22, 56); s.quadraticCurveTo(28, 56, 28, 50); s.lineTo(28, 40); s.lineTo(34, 40); s.lineTo(34, 50);
    s.quadraticCurveTo(34, 62, 22, 62); s.lineTo(12, 62); s.quadraticCurveTo(0, 62, 0, 50); s.lineTo(0, 0);
    return extrude(s, 20).rotateX(Math.PI / 2);
  }],
  ['knoten', 'Skulptur „Knoten“', 'Torusknoten als Deko-Objekt, 90 mm.', () => new THREE.TorusKnotGeometry(28, 9, 200, 24, 2, 3)],
  ['ikosaeder', 'Ikosaeder-Deko', 'Geometrischer Körper, 80 mm.', () => new THREE.IcosahedronGeometry(40, 0)],
  ['spiralvase', 'Spiralvase', 'Verdrehte Sternvase – ideal im Vasenmodus.', () => {
    const g = extrude(stern(8, 40, 32), 150, { steps: 75, curveSegments: 4 });
    const p = g.attributes.position;
    for (let i = 0; i < p.count; i++) {
      const z = p.getZ(i), a = (z / 150) * Math.PI * 0.6, x = p.getX(i), y = p.getY(i);
      p.setXY(i, x * Math.cos(a) - y * Math.sin(a), x * Math.sin(a) + y * Math.cos(a));
    }
    return g.rotateX(-Math.PI / 2);
  }],
  ['tuerschild', 'Türschild', 'Abgerundete Platte 150 × 60 mm zum Beschriften.', () => {
    const s = rundrechteck(150, 60, 10);
    s.holes.push(new THREE.Path().absarc(-62, 0, 2.5, 0, Math.PI * 2, true));
    s.holes.push(new THREE.Path().absarc(62, 0, 2.5, 0, Math.PI * 2, true));
    return flach(extrude(s, 4));
  }],
  ['dodekaeder', 'Briefbeschwerer', 'Massiver Dodekaeder, 60 mm.', () => new THREE.DodecahedronGeometry(30, 0)],
];

// flache Teile (in XY gezeichnet) auf die Druckplatte legen
const flach = (g) => g.rotateX(-Math.PI / 2);

function merge(geos) {
  const all = geos.map((g) => g.toNonIndexed());
  const n = all.reduce((a, g) => a + g.attributes.position.count, 0), arr = new Float32Array(n * 3);
  let o = 0; for (const g of all) { arr.set(g.attributes.position.array, o); o += g.attributes.position.array.length; }
  const m = new THREE.BufferGeometry(); m.setAttribute('position', new THREE.BufferAttribute(arr, 3));
  return m;
}

const exporter = new STLExporter(), liste = [];
for (const [id, name, text, fn] of vorlagen) {
  let g = fn();
  g.deleteAttribute('uv'); g.deleteAttribute('normal');
  g = mergeVertices(g);
  g.rotateX(Math.PI / 2); // Y-oben -> Z-oben (Drucker-Konvention)
  g.computeBoundingBox();
  const b = g.boundingBox; g.translate(-(b.min.x + b.max.x) / 2, -(b.min.y + b.max.y) / 2, -b.min.z);
  g.computeVertexNormals();
  const mesh = new THREE.Mesh(g);
  const data = exporter.parse(mesh, { binary: true });
  fs.writeFileSync(path.join(OUT, id + '.stl'), Buffer.from(data.buffer));
  liste.push({ id, name, text, datei: 'vorlagen/' + id + '.stl' });
  console.log(id.padEnd(20), (data.byteLength / 1024).toFixed(0) + ' KB');
}
fs.writeFileSync(path.join(OUT, 'vorlagen.json'), JSON.stringify(liste, null, 2));
