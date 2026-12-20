# Kdy to bylo? – online hra po Wi-Fi

> Nejjednodušší je Android aplikace: viz [../android/README.md](../android/README.md). Návod níže je pro Termux.

Hostitel spustí na svém telefonu malý server. Ostatní hráči se připojí svými telefony přes QR kód ve stejné Wi-Fi.
Otázky vidí jen hostitel a čte je nahlas, hráči jen zadávají rok a vidí žebříček. Nic se neposílá do internetu.

## Spuštění na Androidu (Termux)

1. Nainstaluj aplikaci **Termux** z F-Droidu.
2. V Termuxu jednou spusť:
   ```
   pkg install nodejs
   termux-setup-storage
   ```
3. Stáhni soubor `dist/kdy-to-bylo-server.js` do složky Stažené.
4. Spusť:
   ```
   node ~/storage/downloads/kdy-to-bylo-server.js
   ```
5. V prohlížeči telefonu otevři **http://localhost:8080**. Nastav počet hráčů, témata a čas a klepni na **Připravit hru**.
6. Hráči naskenují QR kód, napíšou jméno a hraje se.

Server ukončíš v Termuxu klávesami Ctrl+C. Jiný port zvolíš takto: `node kdy-to-bylo-server.js 8081`.

Hráči musí být ve stejné Wi-Fi jako hostitel, nebo připojení na hotspot z hostitelova telefonu.
Když se hráčům nedaří připojit, rozklikni na stránce hostitele „Upravit adresu“ a zadej IP adresu telefonu
(Nastavení → Wi-Fi → podrobnosti sítě).

Na počítači (Windows, Mac, Linux) s nainstalovaným Node.js stačí `node kdy-to-bylo-server.js`.

## Adresy

- `http://localhost:8080/` – hostitel (řídit hru jde jen z telefonu, na kterém server běží)
- `http://<IP>:8080/hrac` – hráči
- `http://localhost:8080/hra` – hra offline (sám nebo více hráčů na jednom telefonu)

## Vývoj

Zdrojové soubory jsou `server.js`, `host.html`, `hrac.html` a `styl.css`; události se berou z `../udalosti.js`.
`node build.js` je zabalí do jednoho souboru `dist/kdy-to-bylo-server.js`.
QR kódy kreslí knihovna qrcode-generator 1.4.4 (Kazuhiko Arase, licence MIT) ve `vendor/qrcode.js`.
