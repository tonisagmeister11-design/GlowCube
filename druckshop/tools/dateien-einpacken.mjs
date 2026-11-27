// Packt alle Dateien aus public/ in dateien.gen.js, damit der Worker sie selbst ausliefern kann.
import fs from 'node:fs'; import path from 'node:path';
const root = path.resolve(import.meta.dirname, '../public'), out = {};
const TYP = { html: 'text/html; charset=utf-8', js: 'text/javascript; charset=utf-8', css: 'text/css; charset=utf-8', json: 'application/json; charset=utf-8', stl: 'model/stl', webp: 'image/webp', jpg: 'image/jpeg', png: 'image/png' };
const BINAER = ['stl', 'webp', 'jpg', 'png'];
(function lauf(d) { for (const f of fs.readdirSync(d)) { const p = path.join(d, f); if (fs.statSync(p).isDirectory()) { lauf(p); continue; }
  const ext = f.split('.').pop(), rel = '/' + path.relative(root, p).split(path.sep).join('/'), buf = fs.readFileSync(p);
  out[rel] = BINAER.includes(ext) ? [TYP[ext], buf.toString('base64'), 1] : [TYP[ext] || 'application/octet-stream', buf.toString('utf8'), 0]; } })(root);
fs.writeFileSync(path.resolve(import.meta.dirname, '../dateien.gen.js'), '// automatisch erzeugt – nicht bearbeiten (npm run deploy)\nexport default ' + JSON.stringify(out) + ';\n');
console.log(Object.keys(out).length, 'Dateien eingepackt');
