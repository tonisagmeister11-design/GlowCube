# GroqBot – KI-Helfer für Minecraft 26.4 (Fabric)

Ein Client-Mod, mit dem du deinem Minecraft-Spieler in normalen Sätzen sagst, was er tun soll.
Eine KI über **Groq** (groq.com, Standard: GPT-OSS 120B) übersetzt deinen Satz in Aufträge, und der Bot erledigt sie selbst:
hinlaufen, graben, abbauen, Drops einsammeln und craften.

> „fahr mehr Holz“ · „hol mir 5 Diamanten“ · „crafte mir eine Steinspitzhacke“ · „bau mir 3 Leitern“

![Menü](docs/menu.png)

## Installation

1. [Fabric Loader](https://fabricmc.net/use/installer/) für **Minecraft 26.4** installieren (Loader 0.20.1 oder neuer).
2. [Fabric API](https://modrinth.com/mod/fabric-api) für 26.4 in den `mods`-Ordner legen.
3. Die fertige Mod als ZIP von der [Download-Seite](https://claude.ai/artifact/8X4z1VTxhWEiPPuXj1fStT) laden, entpacken und
   `groqbot-1.3.0.jar` ebenfalls in den `mods`-Ordner legen.
4. Minecraft mit dem Fabric-Profil starten. Du brauchst **Java 25** (der Minecraft-Launcher bringt das mit).

## Benutzung

* **Strg rechts** öffnet das GroqBot-Menü. (Strg links ist in Minecraft schon „Sprinten“, deshalb rechts.
  Du kannst die Taste unter *Optionen → Steuerung → GroqBot* ändern.)
* **Ende** hält den Bot sofort an.
* Beim ersten Mal auf **Einstellungen** gehen und deinen Groq-API-Key eintragen.
  Den Key gibt es auf [console.groq.com/keys](https://console.groq.com/keys). Mit **Key testen** siehst du gleich, ob er funktioniert.
* Dann unten reinschreiben, was der Bot tun soll, und **Enter** drücken.
* Die Knöpfe **Holz, Stein, Kohle, Eisen, Diamanten, Spitzhacke, Essen** starten sofort einen Auftrag. Dafür braucht es
  keine KI und keinen Key. „Spitzhacke“ craftet die beste, für die das Material da ist.
* **Der Bot spielt im Hintergrund weiter**: Drückst du Escape, öffnest das GroqBot-Menü oder den Chat oder wechselst
  du mit Alt+Tab in ein anderes Fenster, arbeitet er weiter. Das Spiel wird nicht angehalten, solange er einen Auftrag
  hat. Er kann dabei alles: laufen, abbauen, craften (auch an der Werkbank, ohne dein Menü zu schließen), essen
  und kämpfen. Erst wenn alle Aufträge erledigt sind, pausiert das Spiel wie gewohnt.
  Nur wenn du selbst dein Inventar oder eine Truhe offen hast, wartet er, damit ihr euch nicht in die Quere kommt.
  Minecraft muss dafür laufen: Wenn du das Spiel ganz schließt, hört auch der Bot auf.

![Einstellungen](docs/einstellungen.png)

## Was der Bot kann

* **Blöcke abbauen**: Holz (alle Baumarten), Stein, alle Erze und auch alles andere, was Groq als Block-ID angibt.
  Tiefenschiefer-Erze werden automatisch mitgenommen.
* **Wege finden** mit A*-Suche: Er läuft, steigt Stufen hoch, springt bis zu 3 Blöcke runter, gräbt Tunnel
  und gräbt senkrecht nach unten.
* **Erze finden ohne Suchen**: Der Server schickt deinem Minecraft alle Blöcke der geladenen Chunks, auch die
  unter der Erde. Der Bot durchsucht deshalb den ganzen Bereich deiner Sichtweite (bis 12 Chunks, also rund
  190 Blöcke in jede Richtung) und weiß sofort, wo das nächste Erz liegt – wie ein Röntgenblick.
* **Direkt in die Tiefe**: Liegt das Erz tief unten, gräbt er eine Treppe (1 vor, 1 runter) genau in seine Richtung,
  statt oben herumzulaufen. Die Treppe weicht Lava, Wasser und Löchern aus.
* **Beste Höhe**: Ist in der Sichtweite nichts, gräbt er auf die beste Höhe (Diamanten −58, Eisen 16,
  Kohle 45 …) und tunnelt dort weiter, bis er etwas findet.
* **Kram wegwerfen**: Ist das Inventar voll, während er Erze holt, wirft er die wertlosesten Stapel weg
  (zuerst Erde, Kies, Granit, Diorit, Andesit, Tuffstein …, Bruchstein zuletzt) und sammelt das Erz ein.
  Einen Stapel Bruchstein behält er für Steinwerkzeuge. Den weggeworfenen Kram sammelt er nicht wieder auf.
* **Wie viele**: Du kannst immer sagen, wie viele du willst („hol mir 5 Diamanten“). Er hört auf, wenn er
  so viele zusätzlich im Inventar hat.
* **Werkzeug wählen**: Er nimmt das beste Werkzeug aus der Hotbar und holt es bei Bedarf aus dem Inventar.
  Fehlt das richtige Werkzeug (z. B. für Diamanten mindestens eine Eisenspitzhacke), sagt er Bescheid.
* **Drops einsammeln** und **anhalten**, wenn das Inventar voll wird.
* **Hingehen** zu Koordinaten („geh zu 100 64 -20“).
* **Craften**: alles, was im Rezeptbuch freigeschaltet ist. Siehe unten.

### Verteidigen, Essen, Erholen

Das passiert automatisch, solange der Bot einen Auftrag hat – Groq wird dafür nicht gefragt:

* **Verteidigen**: Verliert der Bot Herzen, weil ihn etwas angreift (Zombie, Skelett, Spinne, …), rennt er hin und
  besiegt den Angreifer. Er nimmt dafür das beste **Schwert** aus dem Inventar, ohne Schwert das beste **Werkzeug**
  (Axt, Spitzhacke, Schaufel, Hacke), und sonst die Faust. Er schlägt erst zu, wenn der Schlag die volle Kraft hat.
  Kommen noch mehr Monster auf ihn zu, kümmert er sich auch um die. Danach macht er mit dem Auftrag weiter.
  Fallschaden, Feuer und Ähnliches lösen keinen Kampf aus.
* **Essen**: Hat er Hunger (7 Hungerkeulen oder weniger), isst er das beste Essen aus dem Inventar.
* **Essen besorgen**: Hat er Hunger und nichts zu essen, jagt er kurz Kühe, Schweine, Schafe, Hühner oder Kaninchen,
  sammelt das Fleisch ein, isst und macht dann mit dem Auftrag weiter. Sind keine Tiere in der Nähe, sucht er eine
  Weile. Findet er keine, macht er ohne Essen weiter und versucht es zwei Minuten später noch einmal.
  Mit dem Knopf **Essen** oder z. B. „besorg mir was zu essen“ kannst du das auch selbst starten.
* **Erholen**: Hat er nur noch wenig Leben (`minHealth`), bleibt er stehen, isst sich satt und wartet, bis er
  wieder 4 Herzen mehr hat. Danach geht es weiter.

### Craften

* Der Bot craftet über das Rezeptbuch, genau wie du es mit einem Klick im Rezeptbuch tun würdest.
  2×2-Rezepte macht er direkt im Inventar.
* Für 3×3-Rezepte nimmt er eine Werkbank in Reichweite. Gibt es keine, stellt er seine eigene neben sich auf
  (oder craftet sich erst eine), craftet und baut sie danach wieder ab.
* **Fehlende Zwischenprodukte besorgt er selbst**: Für eine Holzspitzhacke craftet er Bretter, Stöcke und eine
  Werkbank. Fehlt Holz oder Bruchstein, fällt er Bäume oder baut Stein ab.
* **Spitzhacke kaputt?** Geht die Spitzhacke beim Abbauen kaputt (oder ist sie zu schwach, z. B. Holz für Eisenerz),
  craftet er automatisch eine neue: die beste, für die das Material da ist (Diamant > Eisen > Stein > Holz).
  Danach macht er mit dem Auftrag weiter.
* Für Werkzeuge, Bretter, Stöcke, Werkbank, Ofen, Truhe und Fackeln kennt er die Zutaten auch, bevor das Rezept
  freigeschaltet ist. Für alles andere muss das Rezept schon im Rezeptbuch stehen. Das passiert in Minecraft
  automatisch, sobald man eine Zutat davon besitzt.
* **Schmelzen kann er noch nicht.** Eisen- und Goldbarren musst du selbst im Ofen machen.

### Sicherheit

* Er baut keine Blöcke ab, neben denen Wasser oder Lava ist, damit nichts in den Gang läuft.
* Er steht nie über Luft, wenn er nach unten gräbt, und meidet Lava, Feuer, Magma und Kakteen.
* Truhen, Öfen, Betten, Türen, Werkbänke und andere Blöcke mit Inhalt lässt er in Ruhe.

### Was er (noch) nicht kann

Schmelzen (Ofen), Blöcke setzen (Brücken, Säulen), gezielt Monster jagen, Truhen benutzen und den Seed einer Welt
herausfinden.
Fleisch braten geht deshalb auch nicht, er isst es roh. Groq sagt dir das dann auch.

## Einstellungen (`config/groqbot.json`)

| Feld | Standard | Bedeutung |
| --- | --- | --- |
| `apiKey` | – | dein Groq-Key (wird nur lokal gespeichert) |
| `model` | `auto` | `auto` nimmt das beste Chat-Modell, das dein Key nutzen darf (zuerst `openai/gpt-oss-120b`); oder fest eintragen |
| `baseUrl` | `https://api.groq.com/openai/v1` | OpenAI-kompatible Adresse |
| `scanChunks` | `0` | Suchradius in Chunks (1–16), `0` = deine Sichtweite (höchstens 12) |
| `dropJunk` | `true` | bei vollem Inventar wertlosen Kram wegwerfen, um Erze einzusammeln |
| `minHealth` | `8` | bei so wenig Leben (halbe Herzen) macht der Bot eine Pause zum Erholen |
| `echoToChat` | `true` | Antworten zusätzlich im Chat anzeigen (nur für dich sichtbar) |

## Hinweise

* Pro Nachricht geht eine Anfrage an Groq raus. Je nach Groq-Tarif ist das kostenlos (mit Limits) oder kostet ein paar
  Cent. Die Knöpfe brauchen gar keine Anfrage.
* Auf Servern ist so ein Bot oft verboten. Lies die Regeln, bevor du ihn dort benutzt.

## Selbst bauen

```bash
cd groqbot-fabric
./gradlew build          # Ergebnis: build/libs/groqbot-1.3.0.jar (Java 25 nötig)
```

Automatischer Test im echten Spiel. Er baut eine Testwelt und prüft neun Abläufe:

1. 12 Holz farmen.
2. Groq-Antwort „crafte eine Holzspitzhacke“ auswerten: Bretter, Stöcke, Werkbank aufstellen und wieder abbauen.
3. Mit einer fast kaputten Spitzhacke Stein abbauen: Der Bot craftet sich selbst eine neue.
4. Diamant mit nur 3 Eisenbarren: Der Bot craftet erst die Eisenspitzhacke und gräbt dann den Diamanten aus.
5. Mit leerem Inventar 3 Leitern craften: Der Bot fällt erst eine Birke.
6. Beim Holzfällen greift ein Zombie an: Der Bot holt das Schwert aus dem Inventar, besiegt ihn und fällt weiter Holz.
7. Hunger ohne Essen: Der Bot jagt Kühe, isst und fällt danach weiter Holz.
8. Pause-Menü (Escape) offen: Der Bot fällt trotzdem einen Baum, craftet an der Werkbank eine Spitzhacke und isst.
   Das Spiel läuft dabei weiter, das Menü bleibt offen.
9. Diamant 27 Blöcke tief, Inventar voll mit Erde, Bruchstein und Kies: Der Bot wirft Erde weg, gräbt eine Treppe
   runter und holt den Diamanten.

```bash
./gradlew runClientGameTest
# ohne Bildschirm (Linux): Xvfb :77 +extension GLX & DISPLAY=:77 SDL_VIDEO_FORCE_EGL=1 ./gradlew runClientGameTest
```

### Aufbau

| Datei | Inhalt |
| --- | --- |
| `GroqBotClient.java` | Tasten, Tick-Schleife |
| `BotConfig.java` | Einstellungen |
| `ai/GroqApi.java` | Anfragen an die Groq-API (`/models`, `/chat/completions`) |
| `ai/Assistant.java` | Anweisungen an Groq, Spielerzustand, Antwort → Aufträge |
| `bot/Bot.java` | Ablaufsteuerung: suchen, laufen, abbauen, einsammeln, craften, verteidigen, essen, jagen |
| `bot/PathFinder.java` | A*-Wegsuche mit Graben, über mehrere Ticks verteilt |
| `bot/BlockScan.java` | schnelle Blocksuche über Chunk-Sektionen |
| `bot/WorldUtil.java` | begehbar, abbaubar, sicher, bestes Werkzeug, beste Waffe |
| `bot/TaskFactory.java` | Block-/Item-Namen → Auftrag |
| `bot/Recipes.java` | Rezeptbuch lesen, Zutaten planen, welche Spitzhacke |
| `gui/GroqScreen.java`, `gui/SettingsScreen.java` | Menüs |
| `mixin/*` | Abbauen ohne Maustaste, Spiel läuft bei offenem Menü weiter, Werkbank ohne Fenster |
| `mixin/MinecraftMixin.java` | lässt den Bot abbauen, ohne dass Vanilla abbricht |
