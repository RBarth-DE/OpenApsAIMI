# Simple APS – Design-Review & Preset-Ablauf v2

Nov 3, 2026 · @Reiner Barth

## Kurzfazit

Der Plan ist solide: Shadow-first, Option B, harte Caps und "jeder Multiplikator hat einen Besitzer" sind genau richtig. Aus dem Frühstück vom 03.11. wurde aber die falsche Lehre gezogen.

Das Problem war nicht der fehlende Prebolus. Das Problem war, dass der Loop **nach** der Bestätigung (08:19) weiter in 0,35–0,5-U-Häppchen dosiert hat, obwohl er wusste, dass "big" kommt. Ergebnis: 5,70 U in 18 SMBs, Peak 217 mg/dl, IOB 7,5 U am Limit von 8,0 U.

## Prebolus-Frage: Preset-Ablauf v2

Ein voller Prebolus bei der Note wäre gefährlich gewesen, "nichts bis zum Anstieg" ist aber das andere Extrem. 5,2 U um 07:45 bei BZ 104 und ISF 11–24 hätten rechnerisch 57–125 mg/dl Abfall bedeutet. Der Anstieg kam erst um 08:14, gegessen wurde vermutlich gegen 08:00.

Vorschlag: Der Preset läuft in Stufen ab.

1. **Note = scharf schalten, nicht dosieren.** Sofort Pre-Meal-Target bzw. leicht erhöhten TBR aktivieren (V6 `PreMealTarget` existiert). Das bringt etwas Vorlauf und lässt sich per Zero-Temp zurücknehmen.
2. **Hypo-sicherer Mini-Prebolus.** Nur so viel, dass der BZ auch ohne Carbs über einer Untergrenze bleibt (z. B. 90): (BG − Floor) / ISF − IOB-Effekt. Bei BZ 104 sind das grob 0,5–1 U, nicht 5 U. Nur bei stabilem oder steigendem BZ, nie bei fallendem.
3. **Schnelle Bestätigung, großer Schub.** Das ist der eigentliche Hebel. Bei scharfem Preset reicht der erste klare Anstieg für CONFIRMED (z. B. zweimal ≥ +3 mg/dl/5 min oder Beschleunigung > 0). Dann gibt der Loop **einen** großen Teil auf einmal ab: z. B. 40 % der Preset-Insulinmenge minus bereits Gegebenes, gedeckelt durch Max-SMB und IOB. Um 08:19 wären das 2–3 U statt 0,6 U gewesen.
4. **Ablauf.** Kommt innerhalb von 60–75 min kein Anstieg, wird der Preset entschärft.
5. **Optionale Zeitangabe.** `simple big 20` = "ich esse in 20 min", ohne Zahl = jetzt. Die zwei Notes (07:21 und 07:45) zeigen, dass diese Semantik gefehlt hat.

Wo der Peak mit diesem Ablauf gelegen hätte, lässt sich nicht seriös sagen. 217 mg/dl wären es kaum geworden.

## Lücken im Design

Sieben Punkte sollten vor aktivem Dosieren geklärt sein, die ersten drei sind Pflicht.

| # | Punkt | Problem | Vorschlag |
| --- | --- | --- | --- |
| 1 | Max IOB 8 U | Bei "big" der Flaschenhals: Preset rechnet 12,9 U, bei 7,5 U IOB war Schluss. Mit Basal-IOB kommt der Loop nie vor die Kurve. | Mahlzeit-gebundener IOB-Spielraum: erst nach Bestätigung, hart gedeckelt, läuft mit dem Preset aus. |
| 2 | Doppelzählung Preset + Carbs | Engine-COB und Preset dosieren beide auf dieselbe Mahlzeit. | Sind zusätzlich Carbs eingetragen, liefert der Preset nur die Absorptionsform, keine eigene Insulinmenge. |
| 3 | Lerner ohne Persistenz | Zustand nur im Speicher, tägliche Dev-Build-Neustarts löschen ihn. "0,99, nichts gelernt" ist ein Artefakt, kein Ergebnis. | Zustand persistieren, erst dann bewerten. |
| 4 | UAM-Boost | Faktor 1,34 auf 0,4 U SMB = +0,14 U. Engpass sind SMB-Größe und -Takt. | Behalten, aber nicht als Lösung für große Mahlzeiten sehen. |
| 5 | Shadow would-dose | Läuft nicht durch die SafetyGates, wirkt zu optimistisch. | Zusätzlich den Wert nach den Gates loggen. |
| 6 | Analyse von Hand | Einzelne Mahlzeiten aus rotierenden Logs (logcat \~20 min). | Offline-Replay: Nightscout + AAPS-Logs durch die Decision-Layer, Varianten über 30 Tage testen. Nightscout-Felder jetzt festlegen. |
| 7 | Kontext "Slow carb meal" | Doppelt zum Pizza-Preset. | Streichen, nur Pizza-Preset behalten. |

## Boost als AAPS v4

Dass Boost bald als AAPS v4 erscheint, bestätigt Option B. Die Engine unter Simple wird sich dadurch aber upstream ändern.

- **Dünner Adapter** zwischen Simple und `runEngine`: Simple kennt nur eine schmale Schnittstelle. Im besten Fall wird Simple später nur auf das offizielle Boost v4 umgehängt.
- **Golden-Replay-Tests** für die Engine: Gleiche Eingaben müssen gleiche Ausgaben liefern. So zeigt jeder Upstream-Merge sofort, ob sich das Dosierverhalten für Boost und Simple geändert hat.

## Hinweis

Das sind Design-Überlegungen, keine Therapieempfehlung. Alle Zahlen sind Startwerte und müssen im Shadow-Modus an eigenen Tagen bestätigt werden.
