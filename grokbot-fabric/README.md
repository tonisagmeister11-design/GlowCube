# GrokBot – KI-Helfer für Minecraft 26.4 (Fabric)

Ein Client-Mod, mit dem du deinem Minecraft-Spieler in normalen Sätzen sagst, was er tun soll.
Die KI **Grok** (xAI) übersetzt deinen Satz in Aufträge, und der Bot erledigt sie selbst:
hinlaufen, graben, abbauen, Drops einsammeln.

> „fahr mehr Holz“ · „hol mir 5 Diamanten“ · „bau 64 Stein ab und dann noch Kohle“

![Menü](docs/menu.png)

## Installation

1. [Fabric Loader](https://fabricmc.net/use/installer/) für **Minecraft 26.4** installieren (Loader 0.20.1 oder neuer).
2. [Fabric API](https://modrinth.com/mod/fabric-api) für 26.4 in den `mods`-Ordner legen.
3. `dist/grokbot-1.0.0.jar` ebenfalls in den `mods`-Ordner legen.
4. Minecraft mit dem Fabric-Profil starten. Du brauchst **Java 25** (der Minecraft-Launcher bringt das mit).

## Benutzung

* **Strg rechts** öffnet das GrokBot-Menü. (Strg links ist in Minecraft schon „Sprinten“, deshalb rechts.
  Du kannst die Taste unter *Optionen → Steuerung → GrokBot* ändern.)
* **Ende** hält den Bot sofort an.
* Beim ersten Mal auf **Einstellungen** gehen und deinen Grok-API-Key eintragen.
  Den Key gibt es auf [console.x.ai](https://console.x.ai). Mit **Key testen** siehst du gleich, ob er funktioniert.
* Dann unten reinschreiben, was der Bot tun soll, und **Enter** drücken.
* Die Knöpfe **Holz, Stein, Kohle, Eisen, Diamanten** starten sofort einen Auftrag. Dafür braucht es keine KI
  und keinen Key.
* Während ein Menü offen ist, macht der Bot Pause.

![Einstellungen](docs/einstellungen.png)

## Was der Bot kann

* **Blöcke abbauen**: Holz (alle Baumarten), Stein, alle Erze und auch alles andere, was Grok als Block-ID angibt.
  Tiefenschiefer-Erze werden automatisch mitgenommen.
* **Wege finden** mit A*-Suche: Er läuft, steigt Stufen hoch, springt bis zu 3 Blöcke runter, gräbt Tunnel
  und gräbt senkrecht nach unten.
* **Erze suchen**: Sieht er nichts, gräbt er auf die passende Höhe (Diamanten −58, Eisen 16, Kohle 45 …)
  und tunnelt dort weiter, bis er etwas findet.
* **Werkzeug wählen**: Er nimmt das beste Werkzeug aus der Hotbar und holt es bei Bedarf aus dem Inventar.
  Fehlt das richtige Werkzeug (z. B. für Diamanten mindestens eine Eisenspitzhacke), sagt er Bescheid.
* **Drops einsammeln**, **essen**, wenn der Hunger niedrig ist, und **anhalten**, wenn das Leben knapp
  oder das Inventar voll wird.
* **Hingehen** zu Koordinaten („geh zu 100 64 -20“).

### Sicherheit

* Er baut keine Blöcke ab, neben denen Wasser oder Lava ist, damit nichts in den Gang läuft.
* Er steht nie über Luft, wenn er nach unten gräbt, und meidet Lava, Feuer, Magma und Kakteen.
* Truhen, Öfen, Betten, Türen, Werkbänke und andere Blöcke mit Inhalt lässt er in Ruhe.

### Was er (noch) nicht kann

Craften, Blöcke setzen (Brücken, Säulen), kämpfen und Truhen benutzen. Grok sagt dir das dann auch.

## Einstellungen (`config/grokbot.json`)

| Feld | Standard | Bedeutung |
| --- | --- | --- |
| `apiKey` | – | dein xAI-Key (wird nur lokal gespeichert) |
| `model` | `auto` | `auto` nimmt das neueste Grok-Textmodell, das dein Key nutzen darf; sonst z. B. `grok-4` |
| `baseUrl` | `https://api.x.ai/v1` | OpenAI-kompatible Adresse |
| `scanChunks` | `4` | Suchradius in Chunks (1–8) |
| `minHealth` | `8` | bei so wenig Leben (halbe Herzen) hört der Bot auf |
| `echoToChat` | `true` | Antworten zusätzlich im Chat anzeigen (nur für dich sichtbar) |

## Hinweise

* Grok-Anfragen kosten Guthaben auf deinem xAI-Konto. Pro Nachricht geht eine Anfrage raus. Die Knöpfe sind kostenlos.
* Auf Servern ist so ein Bot oft verboten. Lies die Regeln, bevor du ihn dort benutzt.

## Selbst bauen

```bash
cd grokbot-fabric
./gradlew build          # Ergebnis: build/libs/grokbot-1.0.0.jar (Java 25 nötig)
```

Automatischer Test im echten Spiel: Er baut eine Welt, lässt den Bot 12 Holz farmen,
wertet eine Beispiel-Antwort von Grok aus und gräbt einen versteckten Diamanten aus.

```bash
./gradlew runClientGameTest
# ohne Bildschirm (Linux): Xvfb :77 +extension GLX & DISPLAY=:77 SDL_VIDEO_FORCE_EGL=1 ./gradlew runClientGameTest
```

### Aufbau

| Datei | Inhalt |
| --- | --- |
| `GrokBotClient.java` | Tasten, Tick-Schleife |
| `BotConfig.java` | Einstellungen |
| `ai/GrokApi.java` | Anfragen an die xAI-API (`/models`, `/chat/completions`) |
| `ai/Assistant.java` | Anweisungen an Grok, Spielerzustand, Antwort → Aufträge |
| `bot/Bot.java` | Ablaufsteuerung: suchen, laufen, abbauen, einsammeln, essen |
| `bot/PathFinder.java` | A*-Wegsuche mit Graben, über mehrere Ticks verteilt |
| `bot/BlockScan.java` | schnelle Blocksuche über Chunk-Sektionen |
| `bot/WorldUtil.java` | begehbar, abbaubar, sicher, bestes Werkzeug |
| `bot/TaskFactory.java` | Block-/Item-Namen → Auftrag |
| `gui/GrokScreen.java`, `gui/SettingsScreen.java` | Menüs |
| `mixin/MinecraftMixin.java` | lässt den Bot abbauen, ohne dass Vanilla abbricht |
