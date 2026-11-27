// Modelle laden (STL / 3MF / OBJ), vermessen und im 3D-Viewer anzeigen.
import * as THREE from 'three';
import { STLLoader } from 'three/addons/loaders/STLLoader.js';
import { OBJLoader } from 'three/addons/loaders/OBJLoader.js';
import { unzipSync, strFromU8 } from 'three/addons/libs/fflate.module.js';
import { OrbitControls } from 'three/addons/controls/OrbitControls.js';

export const ENDUNGEN = ['stl', '3mf', 'obj'];
export const MAX_BYTES = 25 * 1024 * 1024;

export function endung(name) {
  return (name.split('.').pop() || '').toLowerCase();
}

// Liefert eine einzige BufferGeometry (nicht indiziert, mm, Z nach oben wie im Slicer)
export function parse(buffer, ext) {
  let objekt;
  if (ext === 'stl') objekt = new THREE.Mesh(new STLLoader().parse(buffer));
  else if (ext === 'obj') objekt = new OBJLoader().parse(new TextDecoder().decode(buffer));
  else if (ext === '3mf') return lies3mf(buffer);
  else throw new Error('Dateiformat nicht unterstützt. Erlaubt: STL, 3MF, OBJ');

  objekt.updateMatrixWorld(true);
  const teile = [];
  objekt.traverse((o) => {
    if (!o.isMesh || !o.geometry?.attributes?.position) return;
    let g = o.geometry.index ? o.geometry.toNonIndexed() : o.geometry.clone();
    g.applyMatrix4(o.matrixWorld);
    teile.push(g.attributes.position.array);
  });
  const n = teile.reduce((a, t) => a + t.length, 0);
  if (!n) throw new Error('In der Datei wurde kein 3D-Körper gefunden.');
  const pos = new Float32Array(n);
  let o = 0;
  for (const t of teile) { pos.set(t, o); o += t.length; }
  const geo = new THREE.BufferGeometry();
  geo.setAttribute('position', new THREE.BufferAttribute(pos, 3));
  return geo;
}

// ---------- 3MF (auch Bambu Studio / MakerWorld / PrusaSlicer-Projekte) ----------
// Bambu legt die Meshes in 3D/Objects/*.model ab und verweist per p:path darauf – das kann der Standard-Loader nicht.
function lies3mf(buffer) {
  let zip;
  try { zip = unzipSync(new Uint8Array(buffer)); } catch { throw new Error('Die 3MF-Datei ist beschädigt oder kein gültiges ZIP.'); }
  const dateien = {};
  for (const [name, daten] of Object.entries(zip)) {
    if (!/\.model$/i.test(name)) continue;
    const doc = new DOMParser().parseFromString(strFromU8(daten), 'application/xml');
    if (doc.getElementsByTagName('parsererror').length) continue;
    dateien['/' + name.replace(/^\/+/, '')] = doc;
  }
  const hauptName = Object.keys(dateien).find((n) => /^\/3D\/3dmodel\.model$/i.test(n)) || Object.keys(dateien)[0];
  if (!hauptName) throw new Error('In der 3MF-Datei wurde kein Modell gefunden.');
  const kinder = (el, tag) => [...el.childNodes].filter((n) => n.nodeType === 1 && n.localName === tag);
  const pfadAttr = (el) => el.getAttribute('p:path') || el.getAttributeNS('http://schemas.microsoft.com/3dmanufacturing/production/2015/06', 'path');
  // 3MF-Matrix "m00 m01 m02 m10 m11 m12 m20 m21 m22 m30 m31 m32" (Zeilenvektor) -> THREE.Matrix4
  const matrix = (t) => {
    const m = new THREE.Matrix4();
    if (!t) return m;
    const a = t.trim().split(/\s+/).map(Number);
    if (a.length !== 12 || a.some((x) => !isFinite(x))) return m;
    return m.set(a[0], a[3], a[6], a[9], a[1], a[4], a[7], a[10], a[2], a[5], a[8], a[11], 0, 0, 0, 1);
  };
  const objekte = (datei) => {
    const doc = dateien[datei]; if (!doc) return {};
    if (!doc._obj) { doc._obj = {}; for (const o of doc.getElementsByTagName('*')) if (o.localName === 'object') doc._obj[o.getAttribute('id')] = o; }
    return doc._obj;
  };
  const teile = [];
  const v = new THREE.Vector3();
  function sammle(datei, id, m, tiefe) {
    if (tiefe > 16) return;
    const o = objekte(datei)[id]; if (!o) return;
    const mesh = kinder(o, 'mesh')[0];
    if (mesh) {
      const vs = kinder(mesh, 'vertices')[0], ts = kinder(mesh, 'triangles')[0];
      if (!vs || !ts) return;
      const vert = kinder(vs, 'vertex').map((e) => [+e.getAttribute('x'), +e.getAttribute('y'), +e.getAttribute('z')]);
      const tri = kinder(ts, 'triangle');
      const arr = new Float32Array(tri.length * 9);
      let i = 0;
      for (const t of tri) for (const k of ['v1', 'v2', 'v3']) {
        const p = vert[+t.getAttribute(k)]; if (!p) { i += 3; continue; }
        v.set(p[0], p[1], p[2]).applyMatrix4(m); arr[i++] = v.x; arr[i++] = v.y; arr[i++] = v.z;
      }
      teile.push(arr);
    }
    const comps = kinder(o, 'components')[0];
    if (comps) for (const c of kinder(comps, 'component')) {
      const ziel = pfadAttr(c) || datei;
      sammle(dateien[ziel] ? ziel : datei, c.getAttribute('objectid'), m.clone().multiply(matrix(c.getAttribute('transform'))), tiefe + 1);
    }
  }
  const haupt = dateien[hauptName];
  const build = [...haupt.getElementsByTagName('*')].find((e) => e.localName === 'build');
  const items = build ? kinder(build, 'item').filter((it) => it.getAttribute('printable') !== '0') : [];
  if (items.length) for (const it of items) sammle(pfadAttr(it) || hauptName, it.getAttribute('objectid'), matrix(it.getAttribute('transform')), 0);
  else for (const id of Object.keys(objekte(hauptName))) sammle(hauptName, id, new THREE.Matrix4(), 0);

  const n = teile.reduce((a, t) => a + t.length, 0);
  if (!n) throw new Error('In der 3MF-Datei wurde kein 3D-Körper gefunden.');
  const pos = new Float32Array(n); let o = 0;
  for (const t of teile) { pos.set(t, o); o += t.length; }
  const geo = new THREE.BufferGeometry();
  geo.setAttribute('position', new THREE.BufferAttribute(pos, 3));
  return geo;
}

// Volumen (Divergenzsatz), Oberfläche und Abmessungen
export function vermessen(geo) {
  const p = geo.attributes.position.array;
  let vol = 0, fl = 0;
  let minX = Infinity, minY = Infinity, minZ = Infinity, maxX = -Infinity, maxY = -Infinity, maxZ = -Infinity;
  for (let i = 0; i < p.length; i += 9) {
    const ax = p[i], ay = p[i + 1], az = p[i + 2], bx = p[i + 3], by = p[i + 4], bz = p[i + 5], cx = p[i + 6], cy = p[i + 7], cz = p[i + 8];
    vol += (ax * (by * cz - bz * cy) - ay * (bx * cz - bz * cx) + az * (bx * cy - by * cx)) / 6;
    const ux = bx - ax, uy = by - ay, uz = bz - az, vx = cx - ax, vy = cy - ay, vz = cz - az;
    const nx = uy * vz - uz * vy, ny = uz * vx - ux * vz, nz = ux * vy - uy * vx;
    fl += Math.sqrt(nx * nx + ny * ny + nz * nz) / 2;
    minX = Math.min(minX, ax, bx, cx); maxX = Math.max(maxX, ax, bx, cx);
    minY = Math.min(minY, ay, by, cy); maxY = Math.max(maxY, ay, by, cy);
    minZ = Math.min(minZ, az, bz, cz); maxZ = Math.max(maxZ, az, bz, cz);
  }
  const r = (x) => Math.round(x * 1000) / 1000;
  return {
    volumen: r(Math.abs(vol)), flaeche: r(fl),
    x: r(maxX - minX), y: r(maxY - minY), z: r(maxZ - minZ),
    dreiecke: p.length / 9,
  };
}

// ---------- Druckfertige Datei ----------
// Skaliert auf die bestellte Größe, legt das Teil mittig auf die Platte (Z = 0) und ordnet bei mehreren
// Stück alle Kopien nebeneinander an, solange sie auf die Platte passen. Ergebnis: Binär-STL.
export function druckfertig(geo, skalierung, menge = 1, bauraum = 256, abstand = 6) {
  const src = geo.attributes.position.array, n = src.length / 9;
  let minX = Infinity, minY = Infinity, minZ = Infinity, maxX = -Infinity, maxY = -Infinity;
  for (let i = 0; i < src.length; i += 3) {
    minX = Math.min(minX, src[i]); maxX = Math.max(maxX, src[i]);
    minY = Math.min(minY, src[i + 1]); maxY = Math.max(maxY, src[i + 1]);
    minZ = Math.min(minZ, src[i + 2]);
  }
  const bx = (maxX - minX) * skalierung, by = (maxY - minY) * skalierung, nutz = bauraum - 10;
  const spalten = Math.max(1, Math.floor((nutz + abstand) / (bx + abstand)));
  const zeilen = Math.max(1, Math.floor((nutz + abstand) / (by + abstand)));
  const proPlatte = Math.max(1, Math.min(menge, spalten * zeilen));
  const sp = Math.min(spalten, proPlatte), ze = Math.ceil(proPlatte / sp);
  const gesamtX = sp * bx + (sp - 1) * abstand, gesamtY = ze * by + (ze - 1) * abstand;
  const bytes = 84 + 50 * n * proPlatte;
  const buf = new ArrayBuffer(bytes), dv = new DataView(buf);
  const kopf = 'Layerwerk 3D Print - druckfertig';
  for (let i = 0; i < kopf.length; i++) dv.setUint8(i, kopf.charCodeAt(i));
  dv.setUint32(80, n * proPlatte, true);
  let o = 84;
  for (let k = 0; k < proPlatte; k++) {
    const offX = -gesamtX / 2 + (k % sp) * (bx + abstand) - minX * skalierung;
    const offY = -gesamtY / 2 + Math.floor(k / sp) * (by + abstand) - minY * skalierung;
    const offZ = -minZ * skalierung;
    for (let t = 0; t < n; t++) {
      const j = t * 9, v = [];
      for (let e = 0; e < 3; e++) v.push(src[j + e * 3] * skalierung + offX, src[j + e * 3 + 1] * skalierung + offY, src[j + e * 3 + 2] * skalierung + offZ);
      const ux = v[3] - v[0], uy = v[4] - v[1], uz = v[5] - v[2], wx = v[6] - v[0], wy = v[7] - v[1], wz = v[8] - v[2];
      let nx = uy * wz - uz * wy, ny = uz * wx - ux * wz, nz = ux * wy - uy * wx; const l = Math.hypot(nx, ny, nz) || 1;
      dv.setFloat32(o, nx / l, true); dv.setFloat32(o + 4, ny / l, true); dv.setFloat32(o + 8, nz / l, true); o += 12;
      for (let e = 0; e < 9; e++) { dv.setFloat32(o, v[e], true); o += 4; }
      o += 2;
    }
  }
  return { buffer: buf, proPlatte, platten: Math.ceil(menge / proPlatte) };
}

// ---------- Viewer ----------
export class Viewer {
  constructor(container, { bauraum = 256, hell = false } = {}) {
    this.container = container;
    this.bauraum = bauraum;
    this.renderer = new THREE.WebGLRenderer({ antialias: true, alpha: true, preserveDrawingBuffer: true });
    this.renderer.setPixelRatio(Math.min(devicePixelRatio, 2));
    container.appendChild(this.renderer.domElement);
    this.scene = new THREE.Scene();
    this.camera = new THREE.PerspectiveCamera(40, 1, 0.1, 5000);
    this.controls = new OrbitControls(this.camera, this.renderer.domElement);
    this.controls.enableDamping = true;
    this.controls.autoRotateSpeed = 1.2;
    this.scene.add(new THREE.HemisphereLight(0xffffff, hell ? 0x99a0aa : 0x223344, 1.6));
    const d1 = new THREE.DirectionalLight(0xffffff, 2.2); d1.position.set(1, 2, 1.5); this.scene.add(d1);
    const d2 = new THREE.DirectionalLight(0x88ccff, 0.8); d2.position.set(-1.5, 0.5, -1); this.scene.add(d2);
    this.material = new THREE.MeshStandardMaterial({ color: 0x2b6fd6, roughness: 0.55, metalness: 0.05 });
    this.gruppe = new THREE.Group(); this.scene.add(this.gruppe);
    this._bauraum(hell);
    new ResizeObserver(() => this.groesse()).observe(container);
    this.groesse();
    const loop = () => { this._raf = requestAnimationFrame(loop); this.controls.update(); this.renderer.render(this.scene, this.camera); };
    loop();
  }
  _bauraum(hell) {
    const b = this.bauraum, farbe = hell ? 0x99a3b0 : 0x3a4a63;
    const box = new THREE.LineSegments(new THREE.EdgesGeometry(new THREE.BoxGeometry(b, b, b)),
      new THREE.LineBasicMaterial({ color: farbe, transparent: true, opacity: 0.7 }));
    box.position.y = b / 2;
    const grid = new THREE.GridHelper(b, 16, farbe, farbe);
    grid.material.transparent = true; grid.material.opacity = 0.35;
    this.bauraumObj = new THREE.Group(); this.bauraumObj.add(box, grid);
    this.scene.add(this.bauraumObj);
  }
  groesse() {
    const w = this.container.clientWidth || 300, h = this.container.clientHeight || 300;
    this.renderer.setSize(w, h, false); this.camera.aspect = w / h; this.camera.updateProjectionMatrix();
  }
  // geo: Z-oben in mm; wird zur Anzeige auf Y-oben gedreht, mittig auf die Platte gestellt
  zeige(geo) {
    this.gruppe.clear();
    const g = geo.clone(); g.rotateX(-Math.PI / 2); g.computeBoundingBox();
    const bb = g.boundingBox; g.translate(-(bb.min.x + bb.max.x) / 2, -bb.min.y, -(bb.min.z + bb.max.z) / 2);
    g.computeVertexNormals();
    this.mesh = new THREE.Mesh(g, this.material);
    this.gruppe.add(this.mesh);
    this.setSkalierung(1, true);
  }
  setFarbe(hex) { this.material.color.set(hex); }
  setFehler(fehler) { this.material.emissive.set(fehler ? 0x550000 : 0x000000); }
  setSkalierung(s, kamera = false) {
    this.gruppe.scale.setScalar(s);
    if (kamera) this.kamera();
  }
  kamera() {
    const box = new THREE.Box3().setFromObject(this.gruppe);
    const size = box.getSize(new THREE.Vector3()), mitte = box.getCenter(new THREE.Vector3());
    const r = Math.max(size.length() / 2, 5);
    const dist = r / Math.sin((this.camera.fov * Math.PI) / 360) * 1.05;
    this.controls.target.copy(mitte);
    this.camera.position.copy(mitte).add(new THREE.Vector3(1, 0.75, 1.15).normalize().multiplyScalar(dist));
    this.camera.near = dist / 100; this.camera.far = dist * 20; this.camera.updateProjectionMatrix();
    this.bauraumObj.visible = true;
  }
  zeigeBauraum(ganz) {
    if (!ganz) return this.kamera();
    const b = this.bauraum;
    this.controls.target.set(0, b / 2, 0);
    this.camera.position.set(b * 1.3, b * 1.1, b * 1.5); this.camera.far = b * 20; this.camera.updateProjectionMatrix();
  }
  set autoRotate(v) { this.controls.autoRotate = v; }
}

// Kleine Vorschaubilder für die Vorlagen (ein Renderer für alle)
let thumbR;
export function vorschaubild(geo, farbe = 0x2b6fd6, groesse = 320) {
  if (!thumbR) {
    thumbR = new THREE.WebGLRenderer({ antialias: true, alpha: true, preserveDrawingBuffer: true });
    thumbR.setSize(groesse, groesse);
  }
  const scene = new THREE.Scene();
  scene.add(new THREE.HemisphereLight(0xffffff, 0x223344, 1.7));
  const d = new THREE.DirectionalLight(0xffffff, 2.4); d.position.set(1, 2, 1.5); scene.add(d);
  const g = geo.clone(); g.rotateX(-Math.PI / 2); g.center(); g.computeVertexNormals();
  scene.add(new THREE.Mesh(g, new THREE.MeshStandardMaterial({ color: farbe, roughness: 0.5 })));
  g.computeBoundingSphere();
  const r = g.boundingSphere.radius, cam = new THREE.PerspectiveCamera(35, 1, r / 50, r * 20);
  cam.position.set(1, 0.8, 1.2).normalize().multiplyScalar(r / Math.sin((35 * Math.PI) / 360) * 1.02);
  cam.lookAt(0, 0, 0);
  thumbR.render(scene, cam);
  g.dispose();
  return thumbR.domElement.toDataURL('image/png');
}
