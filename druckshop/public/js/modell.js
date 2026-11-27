// Modelle laden (STL / 3MF / OBJ), vermessen und im 3D-Viewer anzeigen.
import * as THREE from 'three';
import { STLLoader } from 'three/addons/loaders/STLLoader.js';
import { OBJLoader } from 'three/addons/loaders/OBJLoader.js';
import { ThreeMFLoader } from 'three/addons/loaders/3MFLoader.js';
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
  else if (ext === '3mf') objekt = new ThreeMFLoader().parse(buffer);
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
