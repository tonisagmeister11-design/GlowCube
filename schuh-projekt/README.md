# Layerwerk STRATA – 3D-gedruckter Lauf-Sneaker aus TPU

Ein sportlicher Sneaker mit Schnürung. Der Schuh wird **in einem Stück** mit der Sohle nach unten auf dem Bambu Lab P2S gedruckt, dazu eine flach gedruckte Zunge.
Größen: **EU 30** (Kind) und **EU 45** (Herren). Jede andere Größe erzeugt `generator.py`.

![EU 45](bilder/eu45_schraeg.png)

| | | |
|---|---|---|
| ![hinten](bilder/eu45_hinten.png) | ![innen](bilder/eu45_innen.png) | ![Sohle](bilder/eu45_sohle.png) |
| ![oben](bilder/eu45_oben.png) | ![EU 30](bilder/eu30_schraeg.png) | ![Zunge](bilder/zunge.png) |

*Bilder: zweifarbig wie mit Spulenwechsel gedruckt (Sohle hell, Schaft dunkel). EU 30 in Lila/Weiß.*

## Design

| Teil | Was |
|---|---|
| **Zwischensohle** | Geschlossene, glatte Seitenwand mit **3 Fenstern**, durch die man das **Gyroid-Dämpfungsgitter** sieht. Stack Ferse 29 mm, Ballen 19 mm (10 mm Sprengung). Die Ferse steht nach hinten und seitlich über (Heel-Flare), vorne zieht sich die Sohle als Zehenschutz hoch |
| **Laufsohle** | Dreiecks-Profil, 3 Biegerillen im Vorfuß, Boden flach, daher ohne Stützen druckbar |
| **Fußbett** | Fersenschale, **Längsgewölbe-Stütze**, Randwulst |
| **Schaft** | Sportliche, schlanke Leistenform mit flacher, leicht spitzer Zehe. Gepolsterter Kragen, tief an den Knöcheln, hinten hochgezogene, leicht ausgestellte **Fersenlasche** |
| **Schnürung** | Offene Schnürzone mit erhabenen **Ösenleisten**, 6 Ösenpaare (Kind 5). Die Zunge ist separat |
| **Strata-Rippen** | Je Seite 3 Stützrippen von der Sohle zu den Ösen. Beim Zuschnüren ziehen sie den Schaft um den Fuß |
| **Engineered Mesh** | Runde Löcher im Raster, zur Mitte der Mesh-Zonen größer: Luft und Flex am Vorfuß und an den Seiten |
| **Fersenkappe** | Waagrechte **„Layer“-Rillen**, das Markenmotiv |
| **Zunge** | Flach gedruckt, biegt sich von selbst über den Spann. Perforiert, Schnürsenkel-Schlaufe, 3 Layer-Streifen |

## Maße und Prüfungen (vom Generator gemessen)

| | EU 30 | EU 45 |
|---|---|---|
| Außenmaße L × B × H | 213 × 89 × 77 mm | 319 × 124 × 111 mm |
| Innenraum (Leisten) | 200 mm, ~10 mm Zehenspiel | 303 mm, ~15 mm Zehenspiel |
| Gewicht pro Schuh (TPU 90A) | ~185 g | ~442 g |
| Zunge | 113 × 44 mm | 163 × 62 mm |
| Druckplatten | **1 Platte:** beide Schuhe + 2 Zungen | **3 Platten:** linker Schuh, rechter Schuh (je diagonal, 247 von 256 mm), beide Zungen |
| Farbwechsel (optional) | bei **19 mm** | bei **26 mm** |
| Schnürsenkel | 90 cm, rund | 110–120 cm, rund |
| Netz | wasserdicht | wasserdicht |

## Material

| Material | Urteil |
|---|---|
| **Bambu TPU 90A** | ✅ **Empfehlung.** Weich genug für den Alltag, noch gut druckbar |
| Bambu TPU 95A HF | fester und sportlicher, druckt schneller |
| Bambu TPU 85A | weicher, neigt aber zu Düsenverstopfung |
| Schäumendes TPU / PEBA | Premium: leichter und federnder, schwieriger einzustellen |
| TPU for AMS (68D) | ❌ zu hart |

Weiches TPU läuft beim P2S **nur über die externe Spule**. Vor dem Druck **8 h bei 70 °C trocknen**.

## Druck (Bambu Studio, TPU 90A, 0,4-mm-Düse)

| Einstellung | Wert |
|---|---|
| Profil | Bambu TPU 90A, Flow-Dynamics-Kalibrierung aus |
| Düse / Bett | 225–235 °C / 35 °C, strukturierte PEI-Platte mit Klebestift |
| Schicht / Wände / Füllung | 0,2 mm / 3 / 20 % Gyroid |
| **Stützen** | Baum (organisch), 40°, Z-Abstand 0,25 mm. **Nur das Dach der Zehenkappe** braucht welche (~87 cm² bei EU 45). Durch die Schnürzone lassen sie sich herausziehen |
| Brim | 5 mm |
| **Zweifarbig** | In Bambu Studio rechts neben der Schichtvorschau bei der Farbwechsel-Höhe (19 / 26 mm) **„Pause“** einfügen. Wenn der Drucker anhält, die TPU-Spule tauschen und weiterdrucken |
| Druckzeit (Schätzung) | EU 45 ca. 30–40 h pro Schuh, EU 30 ca. 25 h für die Platte |

**Erst testen:** Ein 4 × 4 cm Stück der Sohle drucken (Schnittwerkzeug in Bambu Studio), um Härte und Grip zu prüfen.

## Dateien

| Datei | Wofür |
|---|---|
| `ausgabe/strata_eu45_DRUCK_links.3mf`, `…_rechts.3mf` | **druckfertig**: EU 45, je Schuh eine Platte |
| `ausgabe/strata_eu45_DRUCK_zungen.3mf` | **druckfertig**: beide Zungen EU 45 |
| `ausgabe/strata_eu30_DRUCK_paar_mit_zungen.3mf` | **druckfertig**: EU 30 komplett auf einer Platte |
| `ausgabe/*_info.json` | Messwerte |
| `ausgabe/*.stl` | Einzelteile als STL (werden lokal erzeugt, nicht im Git) |
| `generator.py` | der parametrische Generator |
| `werkzeug/ansicht.html` | Render-Seite (`?f=datei.stl&s=26` für die zweifarbige Ansicht) |

## Andere Größen

```bash
pip install -r requirements.txt
python3 generator.py 42
```

Dauer etwa 1–3 Minuten. Alle Maße (Stack, Sprengung, Gewölbe, Ösen, Mesh, Fenster …) stehen in `parameter()`.

## Ehrliche Grenzen

- **Nur am Bildschirm geprüft.** Passform, Dämpfung und Haltbarkeit zeigt erst ein Probedruck. Gedruckte TPU-Schuhe halten bei täglichem Tragen erfahrungsgemäß einige Monate.
- **Gewicht:** EU 45 wiegt ca. 440 g, schwerer als ein Serien-Laufschuh. Leichter wird er mit dünneren Gitterwänden (`gyroid_wand`) oder Schaum-TPU.
- **Mit Socken tragen.** TPU atmet nicht. Das Mesh hilft, ersetzt aber keine Socke.
- Das Design ist eigenständig: keine Logos oder geschützten Formen von Markenherstellern.
