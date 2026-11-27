# Layerwerk 3D Print – 3D-Druck-Shop

Kunden laden ein 3D-Modell hoch (oder wählen eine von 20 Vorlagen), drehen es im 3D-Viewer,
stellen Größe, Material, Farbe, Festigkeit und Stückzahl ein, sehen sofort den Preis,
geben ihre Adresse an und bezahlen. Du siehst alles im Dashboard.

| Seite | Wofür |
|---|---|
| `/` | Shop: Upload, Vorlagen, 3D-Viewer, Preisrechner, Kasse |
| `/danke.html` | Bestellstatus für den Kunden (Link bekommt er nach dem Bezahlen) |
| `/admin.html` | **Dein Dashboard**: Aufträge, alle Uploads, Preise & Einstellungen |
| `/rechtliches.html` | Impressum, AGB, Widerruf, Datenschutz – **Vorlage, bitte ausfüllen** |

Technik: ein Cloudflare Worker (gratis Tarif reicht), Daten in Cloudflare KV, 3D mit three.js,
Zahlung mit Stripe Checkout (Karte, Apple/Google Pay, EPS, Klarna …).

## Preisberechnung

`public/js/preis.js` – dieselbe Formel im Browser und auf dem Server:

1. Aus der Datei werden Volumen, Oberfläche und Maße berechnet.
2. **Filament** = Hülle (Oberfläche × Wandstärke, massiv) + Innenraum × Füllgrad, × Dichte, × Verschnitt (+12 %).
3. **Druckzeit** = Gramm ÷ Durchsatz (22 g/h), bei „Fein“ × 1,6.
4. **Kosten** = Filament (€/kg) + Maschinenstunden + Grundpreis pro Teil.
5. **Preis pro Teil** = Kosten × Gewinnfaktor (1,8), mindestens 5 €. Mengenrabatt ab 5/10/25 Stück.
6. + Bearbeitung 3 € pro Bestellung + Versand 4,90 € (gratis ab 60 €).

Alle Zahlen änderst du im Dashboard unter **Preise & Einstellungen**; dort siehst du auch Beispielpreise
mit Gewinn. Maximalgröße ist der Bauraum des P2S (256 × 256 × 256 mm); zu große Modelle
werden automatisch verkleinert und lassen sich nicht größer bestellen.

Im Dashboard wird jede Bestellung mit der echten Datei nachgerechnet („✓ Datei geprüft – Preis stimmt“),
falls jemand im Browser am Preis herumspielt.

## Einrichten (einmalig)

```bash
cd druckshop
npm install
npx wrangler login
npx wrangler kv namespace create DATA      # die ausgegebene id in wrangler.toml bei KV_ID_EINTRAGEN eintragen
npx wrangler secret put ADMIN_PASSWORD     # Passwort fürs Dashboard
npm run deploy                             # packt public/ in den Worker und lädt ihn hoch
```

Danach läuft der Shop unter `https://layerwerk-3dprint.<dein-name>.workers.dev`.
Eigene Domain: Cloudflare-Dashboard → Workers → layerwerk-3dprint → Settings → Domains.

### Zahlung mit Stripe aktivieren

Ohne Stripe funktioniert der Shop schon: Kunden bestellen per **Vorkasse/Überweisung**
(Bankdaten im Dashboard eintragen), du setzt den Auftrag nach Zahlungseingang auf „Bezahlt“.

Für Kartenzahlung & Co.:
1. Konto auf https://dashboard.stripe.com anlegen und verifizieren.
2. `npx wrangler secret put STRIPE_SECRET_KEY` → `sk_test_…` zum Testen, später `sk_live_…`.
3. Optional (empfohlen): Stripe → Entwickler → Webhooks → Endpunkt
   `https://<deine-adresse>/api/stripe-webhook`, Ereignis `checkout.session.completed`,
   dann `npx wrangler secret put STRIPE_WEBHOOK_SECRET` mit dem `whsec_…`.
   (Auch ohne Webhook wird die Zahlung erkannt, sobald der Kunde auf die Danke-Seite kommt.)

Testkarte: `4242 4242 4242 4242`, beliebiges Datum in der Zukunft, beliebige CVC.

## Vorlagen austauschen

Die 20 Vorlagen liegen in `public/vorlagen/` und stehen in `vorlagen.json`.
Eigene Vorlage: STL/3MF/OBJ in den Ordner legen und einen Eintrag ergänzen:

```json
{ "id": "mein-modell", "name": "Mein Modell", "text": "Kurze Beschreibung", "datei": "vorlagen/mein-modell.stl" }
```

Die `id` muss gleich dem Dateinamen ohne Endung sein (nur a–z, 0–9, -). Vorschaubild und
„ab“-Preis werden automatisch berechnet. Danach `npm run deploy`.
Die Standard-Vorlagen neu erzeugen: `npm run vorlagen`.

## Ablauf einer Bestellung

1. Kunde bezahlt → Auftrag erscheint im Dashboard unter **Zu erledigen**.
2. Auftrag öffnen → 3D-Vorschau, **Datei herunterladen** (Dateiname enthält Nr., Material, Farbe, Skalierung, Stückzahl),
   Slicer-Einstellungen (Skalierung, Füllung, Schichthöhe) stehen daneben.
3. In Bambu Studio öffnen, skalieren, drucken → Status **Im Druck**.
4. Verpacken, Adresse mit „Adresse kopieren“ → Status **Versendet** + Sendungsnummer.
   Der Kunde sieht den Stand auf seiner Bestellseite.

## Grenzen / Hinweise

* Dateien bis 25 MB (Grenze von Cloudflare KV). Größere Dateien vorher im CAD/Slicer vereinfachen.
* Gratis-Tarif von KV: 1 GB Speicher, 1.000 Schreibvorgänge/Tag – reicht für den Start
  (pro Upload 2, pro Bestellung ca. 3 Schreibvorgänge). Nicht bestellte Uploads löschen sich nach 60 Tagen.
* Die Preisformel ist eine Schätzung. Vergleiche die ersten Aufträge mit dem, was Bambu Studio anzeigt,
  und passe Durchsatz/Wandstärke/Verschnitt im Dashboard an.
* Vor dem Start: Impressum/AGB/Datenschutz ausfüllen (`public/rechtliches.html`) und Gewerbe anmelden.
