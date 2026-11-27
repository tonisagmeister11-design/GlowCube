import { parse, vermessen, Viewer, endung } from './modell.js';
import { mitStandard, berechnePreis, euro, STANDARD } from './preis.js';

const $ = (s, r = document) => r.querySelector(s);
const esc = (s) => String(s ?? '').replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' })[c]);
const STATUS = { offen: 'Offen (unbezahlt)', bezahlt: 'Bezahlt – zu drucken', im_druck: 'Im Druck', versendet: 'Versendet', erledigt: 'Erledigt', storniert: 'Storniert' };
const datum = (s) => new Date(s).toLocaleString('de-AT', { day: '2-digit', month: '2-digit', year: '2-digit', hour: '2-digit', minute: '2-digit' });
const groesse = (b) => (b > 1048576 ? (b / 1048576).toFixed(1) + ' MB' : Math.round(b / 1024) + ' KB');
let token = localStorage.getItem('gc-admin') || '';
let bestellungen = [], cfg = mitStandard(STANDARD), filter = 'zu_tun';

async function api(pfad, opts = {}) {
  const r = await fetch('/api/admin/' + pfad, { ...opts, headers: { authorization: 'Bearer ' + token, ...(opts.body ? { 'content-type': 'application/json' } : {}), ...(opts.headers || {}) } });
  if (r.status === 401) { abmelden(); throw new Error('Nicht angemeldet'); }
  if (!r.ok) throw new Error((await r.json().catch(() => ({}))).fehler || 'Fehler ' + r.status);
  return r;
}
function toast(t, f) { const d = document.createElement('div'); d.className = 'toast' + (f ? ' fehler' : ''); d.textContent = t; document.body.append(d); setTimeout(() => d.remove(), 3500); }

// ---------- Anmeldung ----------
function abmelden() { token = ''; localStorage.removeItem('gc-admin'); $('#app').hidden = true; $('#abmelden').hidden = true; $('#login').hidden = false; }
$('#abmelden').onclick = abmelden;
$('#login').addEventListener('submit', async (e) => {
  e.preventDefault();
  const r = await fetch('/api/admin/login', { method: 'POST', headers: { 'content-type': 'application/json' }, body: JSON.stringify({ passwort: e.target.passwort.value }) });
  const d = await r.json().catch(() => ({}));
  if (!r.ok) return ($('#login-fehler').textContent = d.fehler || 'Anmeldung fehlgeschlagen');
  token = d.token; localStorage.setItem('gc-admin', token); start();
});

async function start() {
  $('#login').hidden = true; $('#app').hidden = false; $('#abmelden').hidden = false;
  try {
    cfg = mitStandard(await (await api('einstellungen')).json());
    await ladeAuftraege();
  } catch (e) { if (token) toast(e.message, true); }
}

// ---------- Tabs ----------
document.querySelectorAll('.tabs button').forEach((b) => (b.onclick = () => {
  document.querySelectorAll('.tabs button').forEach((x) => x.classList.toggle('an', x === b));
  for (const t of ['auftraege', 'uploads', 'einstellungen']) $('#tab-' + t).hidden = t !== b.dataset.tab;
  if (b.dataset.tab === 'uploads') ladeUploads();
  if (b.dataset.tab === 'einstellungen') zeigeEinstellungen();
}));

// ---------- Aufträge ----------
async function ladeAuftraege() {
  const d = await (await api('bestellungen')).json();
  bestellungen = d.bestellungen;
  kpis(d.zahlung);
  zeigeAuftraege();
}
function kpis(zahlung) {
  const bez = bestellungen.filter((b) => !['offen', 'storniert'].includes(b.status));
  const umsatz = bez.reduce((a, b) => a + b.preis.gesamt, 0), gewinn = bez.reduce((a, b) => a + (b.preis.intern?.gewinn || 0), 0);
  const zuTun = bestellungen.filter((b) => ['bezahlt', 'im_druck'].includes(b.status));
  const gramm = zuTun.reduce((a, b) => a + b.preis.grammGesamt, 0), std = zuTun.reduce((a, b) => a + b.preis.stundenGesamt, 0);
  $('#kpis').innerHTML = [
    ['Zu drucken', zuTun.length + (zuTun.length ? ` <small style="font-size:.8rem;color:var(--text3)">${Math.round(gramm)} g · ${std.toFixed(1)} h</small>` : '')],
    ['Unbezahlt', bestellungen.filter((b) => b.status === 'offen').length],
    ['Umsatz (bezahlt)', euro(umsatz)], ['Rohgewinn geschätzt', euro(gewinn)],
    ['Zahlung', zahlung === 'stripe' ? 'Stripe aktiv' : '<span style="color:var(--warn);font-size:1.1rem">Nur Überweisung</span>'],
  ].map(([k, v]) => `<div class="kpi"><span>${k}</span><b>${v}</b></div>`).join('');
}
function zeigeAuftraege() {
  const gruppen = { zu_tun: ['bezahlt', 'im_druck'], offen: ['offen'], versendet: ['versendet'], erledigt: ['erledigt'], storniert: ['storniert'], alle: Object.keys(STATUS) };
  const namen = { zu_tun: 'Zu erledigen', offen: 'Unbezahlt', versendet: 'Versendet', erledigt: 'Erledigt', storniert: 'Storniert', alle: 'Alle' };
  $('#filter').innerHTML = Object.keys(gruppen).map((g) => `<button data-g="${g}" class="${g === filter ? 'an' : ''}">${namen[g]} (${bestellungen.filter((b) => gruppen[g].includes(b.status)).length})</button>`).join('');
  $('#filter').querySelectorAll('button').forEach((b) => (b.onclick = () => { filter = b.dataset.g; zeigeAuftraege(); }));
  const liste = bestellungen.filter((b) => gruppen[filter].includes(b.status));
  $('#auftraege').innerHTML = liste.length ? liste.map((b) => `
    <tr class="klick" data-id="${b.id}">
      <td><b>${esc(b.nr)}</b></td><td>${datum(b.erstellt)}</td>
      <td>${esc(b.kunde.name)}<div class="klein-grau">${esc(b.kunde.plz)} ${esc(b.kunde.ort)}</div></td>
      <td class="ausblenden">${esc(b.modell.name)}<div class="klein-grau">${b.modell.typ === 'vorlage' ? 'Vorlage' : 'Upload'}</div></td>
      <td class="ausblenden"><span class="punkt" style="background:${esc(b.wahl.farbeHex)}"></span>${b.preis.menge} × ${esc(cfg.materialien[b.wahl.material]?.name || b.wahl.material)} ${esc(b.wahl.farbe)}<div class="klein-grau">${b.preis.masse.x} × ${b.preis.masse.y} × ${b.preis.masse.z} mm · ${Math.round(b.preis.grammGesamt)} g</div></td>
      <td><b>${euro(b.preis.gesamt)}</b></td><td><span class="st st-${b.status}">${STATUS[b.status]}</span></td>
    </tr>`).join('') : `<tr><td colspan="7" class="leer">Keine Aufträge in dieser Ansicht.</td></tr>`;
  $('#auftraege').querySelectorAll('tr.klick').forEach((tr) => (tr.onclick = () => oeffneAuftrag(bestellungen.find((b) => b.id === tr.dataset.id))));
}

async function modellDatei(modell) {
  const r = modell.typ === 'upload' ? await api('datei/' + modell.id) : await fetch('/' + modell.datei);
  if (!r.ok) throw new Error('Datei nicht gefunden');
  return { buf: await r.arrayBuffer(), ext: modell.typ === 'upload' ? (r.headers.get('x-ext') || endung(modell.datei)) : endung(modell.datei) };
}
function speichern(buf, name) {
  const a = document.createElement('a'); a.href = URL.createObjectURL(new Blob([buf])); a.download = name; a.click();
  setTimeout(() => URL.revokeObjectURL(a.href), 2000);
}

let dViewer;
function viewerIn(container) {
  dViewer = new Viewer(container, { bauraum: cfg.bauraum });
  dViewer.autoRotate = true;
  return dViewer;
}

async function oeffneAuftrag(b) {
  const w = b.wahl, p = b.preis, k = b.kunde, mat = cfg.materialien[w.material];
  const infill = Math.round((cfg.festigkeit[w.festigkeit]?.infill || 0) * 100), schicht = w.qualitaet === 'fein' ? '0,12' : '0,20';
  const dateiname = `${b.nr}_${(b.modell.name || 'modell').replace(/[^\w-]+/g, '_')}_${w.material}_${w.farbe}_${Math.round(w.skalierung * 1000) / 10}pct_x${p.menge}`;
  $('#detail-inhalt').innerHTML = `
    <div class="zeile" style="justify-content:space-between;margin-bottom:14px;flex-wrap:wrap">
      <div><h2 style="font-size:1.4rem;margin:0">${esc(b.nr)} <span class="st st-${b.status}">${STATUS[b.status]}</span></h2><span class="klein-grau">${datum(b.erstellt)} · ${esc(b.modell.name)}</span></div>
      <button class="knopf zweit klein" id="d-zu">Schließen</button>
    </div>
    <div class="detail">
      <div>
        <div class="mini-viewer" id="d-viewer"><div class="viewer-ober"><span class="chip">Druckfarbe: <b>${esc(w.farbe)}</b></span><span class="chip" id="d-lade">lädt …</span></div></div>
        <div class="zeile" style="margin-top:10px;flex-wrap:wrap">
          <button class="knopf klein" id="d-download">⬇ Datei herunterladen</button>
          <span class="klein-grau" id="d-pruef">Prüfung läuft …</span>
        </div>
        <div class="kasten" style="margin-top:12px"><h4>Slicer-Einstellungen (Bambu Studio)</h4><div class="kv">
          <span>Skalierung</span><span><b>${(w.skalierung * 100).toLocaleString('de-AT', { maximumFractionDigits: 2 })} %</b> → ${p.masse.x} × ${p.masse.y} × ${p.masse.z} mm</span>
          <span>Material</span><span><b>${esc(mat?.name || w.material)}</b> · <span class="punkt" style="background:${esc(w.farbeHex)}"></span>${esc(w.farbe)}</span>
          <span>Füllung</span><span><b>${infill} %</b> (${esc(cfg.festigkeit[w.festigkeit]?.name || w.festigkeit)})</span>
          <span>Schichthöhe</span><span><b>${schicht} mm</b></span>
          <span>Stückzahl</span><span><b>${p.menge}</b></span>
          <span>Schätzung</span><span>${Math.round(p.grammGesamt)} g Filament · ${p.stundenGesamt.toLocaleString('de-AT')} h</span>
        </div></div>
        ${b.hinweis ? `<div class="kasten"><h4>Anmerkung des Kunden</h4>${esc(b.hinweis)}</div>` : ''}
      </div>
      <div>
        <div class="kasten"><h4>Status</h4>
          <select id="d-status">${Object.entries(STATUS).map(([s, t]) => `<option value="${s}" ${s === b.status ? 'selected' : ''}>${t}</option>`).join('')}</select>
          <label style="display:grid;gap:4px;margin-top:10px;font-size:.85rem;color:var(--text2)">Sendungsnummer<input id="d-sendung" value="${esc(b.sendung || '')}" placeholder="z. B. Post-Sendungsnummer"></label>
          <label style="display:grid;gap:4px;margin-top:10px;font-size:.85rem;color:var(--text2)">Interne Notiz<textarea id="d-notiz" rows="2">${esc(b.notiz || '')}</textarea></label>
          <button class="knopf klein" style="margin-top:10px" id="d-speichern">Speichern</button>
        </div>
        <div class="kasten"><h4>Lieferadresse</h4>
          <div id="d-adresse" style="white-space:pre-line">${esc(k.name)}\n${esc(k.strasse)}\n${esc(k.plz)} ${esc(k.ort)}\n${esc(k.land)}</div>
          <div class="klein-grau" style="margin-top:6px"><a href="mailto:${esc(k.email)}?subject=${encodeURIComponent('Deine Bestellung ' + b.nr)}">${esc(k.email)}</a>${k.telefon ? ' · ' + esc(k.telefon) : ''}</div>
          <button class="knopf zweit klein" style="margin-top:8px" id="d-kopieren">Adresse kopieren</button>
        </div>
        <div class="kasten"><h4>Abrechnung</h4><div class="kv">
          <span>Druck</span><span>${euro(p.druck)} (${p.menge} × ${euro(p.stueckpreis)})</span>
          <span>Bearbeitung</span><span>${euro(p.bearbeitung)}</span><span>Versand</span><span>${euro(p.versand)}</span>
          <span>Gesamt</span><span><b>${euro(p.gesamt)}</b></span>
          <span>Kosten</span><span>${euro(p.intern?.kosten)} (Filament ${euro(p.intern?.filamentEuro)})</span>
          <span>Rohgewinn</span><span style="color:var(--gut)"><b>${euro(p.intern?.gewinn)}</b></span>
          <span>Zahlung</span><span>${esc(b.zahlung?.art || '–')}${b.zahlung?.ref ? ` · <a target="_blank" href="https://dashboard.stripe.com/payments/${esc(b.zahlung.ref)}">Stripe</a>` : ''}</span>
        </div></div>
        <div class="kasten"><h4>Verlauf</h4>${(b.verlauf || []).map((v) => `<div class="klein-grau">${datum(v.at)} – ${esc(v.text)}</div>`).join('')}</div>
        <button class="knopf rot klein" id="d-loeschen">Auftrag löschen</button>
      </div>
    </div>`;
  const dlg = $('#detail'); dlg.showModal();
  $('#d-zu').onclick = () => dlg.close();
  $('#d-kopieren').onclick = () => navigator.clipboard.writeText($('#d-adresse').textContent).then(() => toast('Adresse kopiert'));
  $('#d-speichern').onclick = async () => {
    const neu = await (await api('bestellung/' + b.id, { method: 'PATCH', body: JSON.stringify({ status: $('#d-status').value, sendung: $('#d-sendung').value, notiz: $('#d-notiz').value }) })).json();
    Object.assign(b, neu); toast('Gespeichert'); dlg.close(); ladeAuftraege();
  };
  $('#d-loeschen').onclick = async () => { if (!confirm(`Auftrag ${b.nr} endgültig löschen?`)) return; await api('bestellung/' + b.id, { method: 'DELETE' }); dlg.close(); ladeAuftraege(); };

  try {
    const { buf, ext } = await modellDatei(b.modell);
    $('#d-download').onclick = () => speichern(buf, dateiname + '.' + ext);
    const geo = parse(buf, ext), stats = vermessen(geo);
    const v = viewerIn($('#d-viewer')); v.zeige(geo); v.setFarbe(w.farbeHex); v.setSkalierung(w.skalierung, true);
    $('#d-lade').textContent = `${stats.dreiecke.toLocaleString('de-AT')} Dreiecke`;
    // Preis mit der echten Datei nachrechnen – erkennt manipulierte Angaben aus dem Browser
    const echt = berechnePreis(stats, w, cfg);
    const abw = Math.abs(echt.grammGesamt - p.grammGesamt) / Math.max(1, p.grammGesamt);
    $('#d-pruef').innerHTML = abw < 0.03 ? '<span class="pruef-ok">✓ Datei geprüft – Preis stimmt</span>'
      : `<span class="pruef-warn">⚠ Abweichung: Datei ergibt ${Math.round(echt.grammGesamt)} g / ${euro(echt.gesamt)} (bezahlt ${euro(p.gesamt)})</span>`;
  } catch (e) {
    $('#d-lade').textContent = 'Datei fehlt'; $('#d-pruef').textContent = e.message;
  }
}
$('#detail').addEventListener('close', () => { dViewer?.renderer.dispose(); dViewer = null; });

// ---------- Uploads ----------
async function ladeUploads() {
  const { uploads } = await (await api('uploads')).json();
  $('#up-info').textContent = `${uploads.length} hochgeladene Modelle · nicht bestellte werden nach 60 Tagen automatisch gelöscht`;
  $('#uploads').innerHTML = uploads.length ? uploads.map((u) => `
    <div class="up" data-id="${u.id}">
      <b>${esc(u.n)}</b>
      <div class="meta">${datum(u.at)} · ${groesse(u.b)}${u.d ? ` · ${u.d.join(' × ')} mm` : ''}<br>
      ${u.o ? `<span style="color:var(--gut)">✓ ${u.o}× bestellt</span>` : `nicht bestellt${u.ablauf ? ' · läuft ab ' + new Date(u.ablauf).toLocaleDateString('de-AT') : ''}`}</div>
      <div class="zeile"><button class="knopf klein" data-a="ansehen">Ansehen</button><button class="knopf zweit klein" data-a="laden">⬇</button><button class="knopf rot klein" data-a="weg">Löschen</button></div>
    </div>`).join('') : '<p class="leer">Noch keine Uploads.</p>';
  $('#uploads').querySelectorAll('.up').forEach((karte) => {
    const u = uploads.find((x) => x.id === karte.dataset.id), modell = { typ: 'upload', id: u.id, datei: u.n };
    karte.querySelector('[data-a=laden]').onclick = async () => { const { buf } = await modellDatei(modell); speichern(buf, u.n); };
    karte.querySelector('[data-a=weg]').onclick = async () => { if (!confirm(`„${u.n}“ löschen?`)) return; await api('datei/' + u.id, { method: 'DELETE' }); karte.remove(); };
    karte.querySelector('[data-a=ansehen]').onclick = async () => {
      $('#detail-inhalt').innerHTML = `<div class="zeile" style="justify-content:space-between;margin-bottom:12px"><h2 style="font-size:1.3rem;margin:0;word-break:break-word">${esc(u.n)}</h2><button class="knopf zweit klein" id="d-zu">Schließen</button></div>
        <div class="mini-viewer" id="d-viewer" style="height:min(70vh,560px)"><div class="viewer-ober"><span class="chip" id="d-lade">lädt …</span></div></div>`;
      $('#detail').showModal(); $('#d-zu').onclick = () => $('#detail').close();
      try {
        const { buf, ext } = await modellDatei(modell), geo = parse(buf, ext), s = vermessen(geo);
        viewerIn($('#d-viewer')).zeige(geo);
        $('#d-lade').innerHTML = `<b>${s.x.toFixed(1)} × ${s.y.toFixed(1)} × ${s.z.toFixed(1)}</b> mm · ${(s.volumen / 1000).toFixed(1)} cm³`;
      } catch (e) { $('#d-lade').textContent = e.message; }
    };
  });
}

// ---------- Einstellungen ----------
function zeigeEinstellungen() {
  const c = structuredClone(cfg), t = $('#tab-einstellungen');
  const zahl = (key, label, hilfe, step = '0.01') => `<label>${label}<input type="number" step="${step}" data-k="${key}" value="${c[key]}"><small>${hilfe}</small></label>`;
  t.innerHTML = `
    <div class="einst">
      <div class="panel"><h3>Kalkulation</h3>
        ${zahl('gewinnFaktor', 'Gewinnfaktor', 'Herstellkosten × Faktor = Stückpreis. 1,8 = 80 % Aufschlag')}
        ${zahl('mindestpreisStueck', 'Mindestpreis pro Teil (€)', 'Kleinteile kosten nie weniger')}
        ${zahl('grundpreisStueck', 'Grundpreis pro Teil (€)', 'Rüsten, Platte abnehmen, Stützen entfernen')}
        ${zahl('bearbeitungAuftrag', 'Bearbeitung pro Bestellung (€)', 'Verpackung + Abwicklung')}
        ${zahl('maschineProStunde', 'Maschinenkosten (€/h)', 'Strom (~0,1 €), Verschleiß, Düsen, Rücklagen')}
      </div>
      <div class="panel"><h3>Druck & Material</h3>
        ${zahl('grammProStunde', 'Durchsatz (g/h)', 'Wie viel Filament der P2S im Schnitt pro Stunde verdruckt', '1')}
        ${zahl('wandstaerke', 'Wand/Deckel-Stärke (mm)', 'Massiver Anteil an der Oberfläche', '0.1')}
        ${zahl('verschnitt', 'Verschnittfaktor', '1,12 = +12 % für Stützen, Brim, Spülen', '0.01')}
        ${zahl('bauraum', 'Bauraum (mm)', 'P2S: 256', '1')}
        ${zahl('maxMenge', 'Max. Stückzahl pro Bestellung', '', '1')}
      </div>
      <div class="panel"><h3>Versand</h3>
        ${zahl('versand', 'Versandkosten (€)', 'z. B. Post Päckchen')}
        ${zahl('versandFreiAb', 'Versandkostenfrei ab (€)', 'Bestellwert ohne Versand')}
        <label>Preis-Hinweis<input data-k="hinweisPreis" value="${esc(c.hinweisPreis)}"><small>z. B. „Gemäß § 6 UStG (Kleinunternehmer) wird keine USt. berechnet.“</small></label>
      </div>
      <div class="panel"><h3>Materialien</h3>
        <div class="reihe klein-grau"><span>Name</span><span>€/kg</span><span>g/cm³</span><span>aktiv</span></div>
        ${Object.entries(c.materialien).map(([id, m]) => `<div class="reihe" data-m="${id}"><input data-f="name" value="${esc(m.name)}"><input data-f="preisKg" type="number" step="0.5" value="${m.preisKg}"><input data-f="dichte" type="number" step="0.01" value="${m.dichte}"><input data-f="aktiv" type="checkbox" ${m.aktiv !== false ? 'checked' : ''} style="width:22px;height:22px"></div>`).join('')}
      </div>
      <div class="panel"><h3>Farben (im Lager)</h3><div id="e-farben"></div><button class="knopf zweit klein" id="e-farbe-neu">+ Farbe</button></div>
      <div class="panel"><h3>Überweisung (falls kein Stripe)</h3>
        ${['inhaber', 'iban', 'bic', 'bank'].map((f) => `<label>${{ inhaber: 'Kontoinhaber', iban: 'IBAN', bic: 'BIC', bank: 'Bank' }[f]}<input data-u="${f}" value="${esc(c.ueberweisung[f] || '')}"></label>`).join('')}
      </div>
      <div class="panel"><h3>Beispielpreise</h3><div id="e-beispiel" class="kv" style="font-size:.9rem"></div></div>
    </div>
    <div class="zeile" style="margin:18px 0 40px"><button class="knopf" id="e-speichern">Einstellungen speichern</button><button class="knopf zweit" id="e-standard">Auf Standard zurücksetzen</button></div>`;

  const farben = () => {
    $('#e-farben').innerHTML = c.farben.map((f, i) => `<div class="reihe-f" data-i="${i}"><input type="color" value="${f.hex}"><input value="${esc(f.name)}"><code class="klein-grau">${f.hex}</code><button class="knopf rot klein">✕</button></div>`).join('');
    $('#e-farben').querySelectorAll('.reihe-f').forEach((r) => {
      const i = Number(r.dataset.i), [col, name] = r.querySelectorAll('input');
      col.oninput = () => { c.farben[i].hex = col.value; r.querySelector('code').textContent = col.value; };
      name.oninput = () => (c.farben[i].name = name.value);
      r.querySelector('button').onclick = () => { c.farben.splice(i, 1); farben(); };
    });
  };
  farben();
  $('#e-farbe-neu').onclick = () => { c.farben.push({ name: 'Neue Farbe', hex: '#888888' }); farben(); };

  const einlesen = () => {
    t.querySelectorAll('[data-k]').forEach((i) => (c[i.dataset.k] = i.type === 'number' ? Number(i.value) : i.value));
    t.querySelectorAll('[data-m]').forEach((r) => r.querySelectorAll('[data-f]').forEach((i) => (c.materialien[r.dataset.m][i.dataset.f] = i.type === 'checkbox' ? i.checked : i.type === 'number' ? Number(i.value) : i.value)));
    t.querySelectorAll('[data-u]').forEach((i) => (c.ueberweisung[i.dataset.u] = i.value.trim()));
  };
  const beispiel = () => {
    einlesen();
    // Würfel 20 mm, Becher Ø80×100 (Hülle), massiver Block 100³
    const proben = [['Würfel 20 mm', { volumen: 8000, flaeche: 2400, x: 20, y: 20, z: 20 }], ['Becher Ø 80 × 100 mm', { volumen: 120000, flaeche: 55000, x: 80, y: 80, z: 100 }],
      ['Block 100 × 100 × 100 mm', { volumen: 1e6, flaeche: 60000, x: 100, y: 100, z: 100 }]];
    const mat = Object.keys(c.materialien).find((k) => c.materialien[k].aktiv !== false) || 'PLA';
    $('#e-beispiel').innerHTML = proben.map(([n, s]) => {
      try { const p = berechnePreis(s, { material: mat, festigkeit: 'standard', qualitaet: 'normal', menge: 1, skalierung: 1 }, c); return `<span>${n}</span><span><b>${euro(p.stueckpreis)}</b> · ${Math.round(p.grammStueck)} g · Gewinn ${euro(p.intern.gewinn - p.bearbeitung)}</span>`; }
      catch (e) { return `<span>${n}</span><span>${esc(e.message)}</span>`; }
    }).join('') + `<span></span><span class="klein-grau">${esc(c.materialien[mat].name)}, 15 % Füllung, ohne Bearbeitung/Versand</span>`;
  };
  t.addEventListener('input', beispiel); beispiel();
  $('#e-speichern').onclick = async () => {
    einlesen();
    try { cfg = mitStandard(await (await api('einstellungen', { method: 'PUT', body: JSON.stringify(c) })).json()); toast('Gespeichert – gilt ab sofort im Shop'); }
    catch (e) { toast(e.message, true); }
  };
  $('#e-standard').onclick = () => { if (confirm('Alle Preise auf Standard zurücksetzen?')) { cfg = mitStandard(STANDARD); zeigeEinstellungen(); } };
}

if (token) start(); else abmelden();
setInterval(() => { if (token && !$('#tab-auftraege').hidden && !$('#detail').open) ladeAuftraege().catch(() => {}); }, 60000);
