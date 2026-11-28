# Layerwerk FLUX – 3D-gedruckter Slip-on-Schuh

Ein Schuh aus **einem Stück**, gedruckt mit der Sohle nach unten auf dem Bambu Lab P2S.
Größen: **EU 30** (Kind) und **EU 45** (Herren). Jede andere Größe erzeugt `generator.py`.

![EU 45](bilder/eu45_schraeg.png)

| | | |
|---|---|---|
| ![vorne](bilder/eu45_vorne.png) | ![hinten](bilder/eu45_hinten.png) | ![Sohle](bilder/eu45_sohle.png) |
| ![oben](bilder/eu45_oben.png) | ![EU 30](bilder/eu30_schraeg.png) | |

## Design

| Teil | Was | Warum |
|---|---|---|
| **Laufsohle** | 2,8 mm massiv, Dreiecks-Profil 1,5 mm tief, 3 Biegerillen im Vorfuß, Gummirand rundum | Grip, der Fuß kann abrollen, das Gitter ist unten geschützt |
| **Zwischensohle** | Gyroid-Gitter, an den Seiten sichtbar. Zellen 9 mm (Vorfuß) bis 11 mm (Ferse), Wand 1,1 mm (Kind 7–8,5 mm / 0,9 mm) | Dämpfung wie bei Lattice-Laufschuhen, leicht, sieht krass aus |
| **Sprengung** | Ferse 24 mm, Ballen 15 mm (Kind 18 / 12) | angenehmes Abrollen, ohne Stützen druckbar (Boden flach) |
| **Fußbett** | 2,5 mm Platte, Fersenschale 5 mm, **Längsgewölbe-Stütze** innen, Randwulst | Halt und Komfort, der Fuß rutscht nicht |
| **Oberschuh** | 2,2 mm Schale (Kind 1,9) mit **Voronoi-Perforation**, deren Kanten weich auslaufen | Luft, Flexibilität, geringes Gewicht |
| **Seitenband** | geschlossene Fersen- und Zehenkappe, geschwungene **Zierlinie** von der Ferse zur Zehe | Stabilität und Dynamik |
| **Ferse** | waagrechte **„Layer“-Rillen**, das Markenmotiv | Wiedererkennung: Layerwerk |
| **Einstieg** | großer Slip-on-Einstieg, **runder Polsterwulst** am Rand, **Fersenlasche mit Griffloch** | ohne Schnürsenkel einfach reinschlüpfen, nichts drückt |

## Maße und Prüfungen (vom Generator gemessen)

| | EU 30 | EU 45 |
|---|---|---|
| Außenmaße L × B × H | 209 × 90 × 77 mm | 315 × 126 × 108 mm |
| **Innenraum** (Länge × Ballenbreite) | 197 × 76 mm | 300 × 110 mm |
| typischer Fuß | ~188 × 73 mm | ~285 × 106 mm |
| Zehenspiel / Breitenreserve | 9 mm / +3 mm | 15 mm / +4 mm |
| Gewicht (TPU 90A) | ~162 g pro Schuh | ~411 g pro Schuh |
| Druckplatte | **Paar auf einer Platte** | **ein Schuh pro Platte, um 42° gedreht** (braucht 246 mm von 256) |
| Netz | wasserdicht, 0,6 Mio. Dreiecke | wasserdicht, 1,0 Mio. Dreiecke |

EU 45 ist länger als die Platte (315 mm). Diagonal gedreht passt er trotzdem in einem Stück. Das ist in den Druckdateien schon so eingestellt.

## Material

Grundlage ist die Recherche zu Formism Arc Clog, Snapmaker-Clogs, Hackaday und den Bambu-Datenblättern.

| Material | Urteil |
|---|---|
| **Bambu TPU 90A** | ✅ **Empfehlung.** Das Bewährte für gedruckte Schuhe: weich genug für den Alltag, noch gut druckbar |
| Bambu TPU 95A HF | etwas härter und sportlicher, druckt schneller. Gut für Sohle und Gitter, insgesamt aber fester |
| Bambu TPU 85A | weicher, neigt aber zu Düsenverstopfung. Nur für Erfahrene |
| Schäumendes TPU (colorFabb varioShore) / PEBA (Siraya Rebound) | Premium: leichter, federnder, aber schwieriger einzustellen |
| TPU for AMS (68D) | ❌ viel zu hart |

**Wichtig für den P2S:** Weiches TPU läuft **nur über die externe Spule**, nicht durchs AMS. Vor dem Druck **8 h bei 70 °C trocknen**.

## Druckeinstellungen (Bambu Studio, TPU 90A, 0,4-mm-Düse)

| Einstellung | Wert |
|---|---|
| Profil | Bambu TPU 90A (Standard-Durchfluss ca. 3,2–3,6 mm³/s), Flow-Dynamics-Kalibrierung **aus** |
| Düse / Bett | 225–235 °C / 35 °C, strukturierte PEI-Platte mit Klebestift |
| Schichthöhe | 0,2 mm |
| Wände | 3 |
| Füllung | 20 % Gyroid. Die dünnen Teile werden automatisch massiv |
| Ober-/Unterschichten | 4 / 4 |
| **Stützen** | **Baum (organisch), Überhangwinkel 40°, Z-Abstand 0,25 mm, wenig Kontaktfläche.** Nötig nur **in der Zehenkappe** (Dach, ~87 cm² bei EU 45). Durch den Einstieg lassen sie sich herausziehen |
| Brim | 5 mm (bei EU 45 empfohlen, große Grundfläche) |
| Druckzeit (Schätzung) | EU 45 ca. 25–35 h pro Schuh, EU 30 ca. 20–25 h fürs Paar |

**Vorher testen:** Druck zuerst ein 4 × 4 cm Stück der Sohle (in Bambu Studio mit dem Schnittwerkzeug), um Weichheit und Grip zu prüfen.

## Dateien

| Datei | Wofür |
|---|---|
| `ausgabe/flux_eu45_DRUCK_rechts.3mf`, `…_links.3mf` | **druckfertig**: EU 45, schon diagonal auf der Platte |
| `ausgabe/flux_eu30_DRUCK_paar.3mf` | **druckfertig**: EU 30, linker und rechter Schuh auf einer Platte |
| `ausgabe/*_info.json` | Messwerte |
| `ausgabe/*.stl` | Einzelschuhe als STL (werden lokal erzeugt, nicht im Git) |
| `generator.py` | der parametrische Generator |
| `werkzeug/ansicht.html` | Render-Seite für die Vorschaubilder |

## Andere Größen erzeugen

```bash
pip install -r requirements.txt
python3 generator.py 42        # EU 42 -> ausgabe/flux_eu42_…
```

Dauer etwa 1–3 Minuten. Ab etwa EU 38 legt der Generator jeden Schuh einzeln diagonal auf die Platte, darunter beide auf eine. Alle Maße (Sohlendicke, Gewölbe, Lochgröße, Gitter …) stehen oben in `parameter()`.

## Ehrliche Grenzen

- **Nur am Bildschirm geprüft.** Passform, Dämpfung und Haltbarkeit muss ein echter Probedruck zeigen. Erfahrungswerte anderer: gedruckte TPU-Schuhe halten bei täglichem Tragen einige Monate.
- **Gewicht:** EU 45 wiegt ca. 410 g, etwas mehr als ein Sneaker. Leichter wird er mit dünneren Gitterwänden (`gyroid_wand`) oder Schaum-TPU.
- **Mit Socken tragen.** TPU atmet nicht. Die Perforation hilft, ersetzt aber keine Socke.
- Slip-on ohne Schnürung: Der Halt kommt aus Fersenschale, Kragen und Form. Für Sport ist der Schuh nicht gedacht.
