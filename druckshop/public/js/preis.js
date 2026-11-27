// Preisberechnung – wird von der Website UND vom Server benutzt (gleiche Formel, gleiches Ergebnis).
// Alle Werte lassen sich im Dashboard unter "Einstellungen" ändern.

export const STANDARD = {
  shopName: 'Layerwerk 3D Print',
  bauraum: 256, // Bambu Lab P2S: 256 × 256 × 256 mm
  materialien: {
    PLA: { name: 'PLA', text: 'Standard, matt, für fast alles', preisKg: 22, dichte: 1.24, aktiv: true },
    PETG: { name: 'PETG', text: 'Robust, wetter- & spülwasserfest', preisKg: 24, dichte: 1.27, aktiv: true },
    SILK: { name: 'PLA Silk', text: 'Seidenglanz, ideal für Deko', preisKg: 28, dichte: 1.24, aktiv: false },
    TPU: { name: 'TPU', text: 'Flexibel, gummiartig', preisKg: 38, dichte: 1.21, aktiv: false },
  },
  farben: [
    { name: 'Schwarz', hex: '#1d1d1f' }, { name: 'Weiß', hex: '#f2f2f0' }, { name: 'Grau', hex: '#8a8d91' },
    { name: 'Rot', hex: '#d22f2f' }, { name: 'Blau', hex: '#2b6fd6' }, { name: 'Grün', hex: '#2f9e55' },
    { name: 'Gelb', hex: '#f2c230' }, { name: 'Orange', hex: '#f07a22' }, { name: 'Lila', hex: '#7c4dcc' },
    { name: 'Pink', hex: '#ec6fb0' },
  ],
  festigkeit: {
    leicht: { name: 'Leicht', text: '10 % Füllung', infill: 0.10 },
    standard: { name: 'Standard', text: '15 % Füllung', infill: 0.15 },
    stabil: { name: 'Stabil', text: '35 % Füllung', infill: 0.35 },
    massiv: { name: 'Massiv', text: '100 % Füllung', infill: 1.0 },
  },
  qualitaet: {
    normal: { name: 'Normal', text: '0,20 mm Schichten', zeitFaktor: 1.0, aufschlag: 0 },
    fein: { name: 'Fein', text: '0,12 mm Schichten', zeitFaktor: 1.6, aufschlag: 0 },
  },
  wandstaerke: 1.2,        // mm Außenwände + Deckel/Boden (wird als Hülle über die Oberfläche gerechnet)
  verschnitt: 1.12,        // +12 % für Stützmaterial, Brim, Spülen beim Farbwechsel
  grammProStunde: 22,      // durchschnittlicher Durchsatz des P2S bei 0,2 mm
  maschineProStunde: 1.2,  // Strom, Verschleiß, Düsen, Druckplatte (€/h)
  grundpreisStueck: 1.0,   // Rüsten, Entnehmen, Nacharbeit pro Teil (€)
  bearbeitungAuftrag: 3.0, // Verpackung + Abwicklung pro Bestellung (€)
  gewinnFaktor: 1.8,       // Kosten × Faktor = Verkaufspreis  (1.8 = 80 % Aufschlag)
  mindestpreisStueck: 5.0, // kein Teil billiger als das (€)
  mengenrabatt: [{ ab: 5, rabatt: 0.10 }, { ab: 10, rabatt: 0.15 }, { ab: 25, rabatt: 0.20 }],
  versand: 4.9,
  versandFreiAb: 60,      // ab diesem Bestellwert gratis; 0 = Versand immer bezahlen
  maxMenge: 100,
  hinweisPreis: 'Endpreise. Kleinunternehmer gemäß § 6 Abs. 1 Z 27 UStG – keine USt.',
  kontaktEmail: '', // im Dashboard eintragen – erscheint im Impressum
  ueberweisung: { inhaber: '', iban: '', bic: '', bank: '' },
  push: { thema: '' }, // ntfy.sh-Thema für Handy-Benachrichtigungen
};

const r2 = (x) => Math.round(x * 100) / 100;

// Einstellungen aus dem Dashboard über den Standard legen (fehlende Felder bleiben Standard)
export function mitStandard(cfg) {
  const c = { ...STANDARD, ...(cfg || {}) };
  for (const k of ['materialien', 'festigkeit', 'qualitaet', 'ueberweisung', 'push']) c[k] = { ...STANDARD[k], ...((cfg || {})[k] || {}) };
  return c;
}

// stats: Werte des Modells in mm bei Skalierung 1 { volumen (mm³), flaeche (mm²), x, y, z (mm) }
export function masse(stats, skalierung) {
  const s = skalierung;
  return {
    x: stats.x * s, y: stats.y * s, z: stats.z * s,
    volumen: Math.abs(stats.volumen) * s * s * s,
    flaeche: stats.flaeche * s * s,
  };
}

export function passtInDrucker(m, cfg) {
  const b = cfg.bauraum;
  return m.x <= b && m.y <= b && m.z <= b && m.x > 0.5 && m.y > 0.5 && m.z > 0.2;
}

export function berechnePreis(stats, wahl, cfgRoh) {
  const cfg = mitStandard(cfgRoh);
  const mat = cfg.materialien[wahl.material];
  const fest = cfg.festigkeit[wahl.festigkeit] || cfg.festigkeit.standard;
  const qual = cfg.qualitaet[wahl.qualitaet] || cfg.qualitaet.normal;
  if (!mat || mat.aktiv === false) throw new Error('Material nicht verfügbar');
  const menge = Math.max(1, Math.min(cfg.maxMenge, Math.floor(Number(wahl.menge) || 1)));
  const m = masse(stats, Number(wahl.skalierung) || 1);
  if (!passtInDrucker(m, cfg)) throw new Error(`Modell passt nicht in den Bauraum (max. ${cfg.bauraum} mm je Seite)`);

  // Filament: Hülle (Oberfläche × Wandstärke) ist voll, Inneres nur zu "infill" gefüllt
  const huelle = Math.min(m.volumen, m.flaeche * cfg.wandstaerke);
  const innen = Math.max(0, m.volumen - huelle);
  const mm3 = huelle + innen * fest.infill;
  const gramm = (mm3 / 1000) * mat.dichte * cfg.verschnitt;
  const stunden = (gramm / cfg.grammProStunde) * qual.zeitFaktor + 0.08; // + Aufheizen/Kalibrieren

  const kostenFilament = (gramm / 1000) * mat.preisKg;
  const kostenMaschine = stunden * cfg.maschineProStunde;
  const kostenStueck = kostenFilament + kostenMaschine + cfg.grundpreisStueck;
  const stueck = Math.max(cfg.mindestpreisStueck, kostenStueck * cfg.gewinnFaktor * (1 + (qual.aufschlag || 0)));

  let rabatt = 0;
  for (const st of cfg.mengenrabatt || []) if (menge >= st.ab) rabatt = Math.max(rabatt, st.rabatt);
  const druck = r2(stueck * menge * (1 - rabatt));
  const bearbeitung = r2(cfg.bearbeitungAuftrag);
  const zwischensumme = r2(druck + bearbeitung);
  const versand = cfg.versandFreiAb > 0 && zwischensumme >= cfg.versandFreiAb ? 0 : r2(cfg.versand);
  const gesamt = r2(zwischensumme + versand);
  const kosten = r2((kostenFilament + kostenMaschine + cfg.grundpreisStueck) * menge);

  return {
    menge, rabatt, masse: { x: r2(m.x), y: r2(m.y), z: r2(m.z), volumenCm3: r2(m.volumen / 1000) },
    grammStueck: r2(gramm), grammGesamt: r2(gramm * menge),
    stundenStueck: r2(stunden), stundenGesamt: r2(stunden * menge),
    stueckpreis: r2(stueck * (1 - rabatt)), druck, bearbeitung, versand, gesamt,
    // nur fürs Dashboard interessant:
    intern: { kosten, gewinn: r2(druck + bearbeitung - kosten), filamentEuro: r2(kostenFilament * menge) },
  };
}

export const euro = (x) => (Number(x) || 0).toLocaleString('de-AT', { style: 'currency', currency: 'EUR' });
