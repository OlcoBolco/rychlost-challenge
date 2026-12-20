# Kdy to bylo? – Android aplikace

Aplikace obsahuje celou hru i server pro online mód. Termux není potřeba.

**Stažení:** https://github.com/OlcoBolco/rychlost-challenge/releases/download/kdy-to-bylo-android/kdy-to-bylo.apk

1. Otevři odkaz v telefonu a stáhni `kdy-to-bylo.apk`.
2. Otevři stažený soubor a nainstaluj ho. Telefon se zeptá, jestli povolit instalaci z prohlížeče: povol.
3. Spusť aplikaci **Kdy to bylo?**, zvol **Online** a potom **Otevřít online hru**.
4. Hráči ve stejné Wi-Fi (nebo na hotspotu z tvého telefonu) naskenují QR kód.

Aplikaci nech během hry otevřenou. APK sestavuje GitHub Actions (`.github/workflows/android.yml`) po každé změně ve složce `kdy-to-bylo/`. Nová verze se nainstaluje přes starou a hry zůstanou uložené.

## Fotky a ukládání

- **Fotky:** u každé otázky uvidí hráči fotku z Wikipedie, ne text otázky. Fotku hledá telefon hostitele (výrazy jsou v `obrazky.js`), takže telefony potřebují internet. Bez internetu hra funguje dál, jen bez fotek. Vypnout se dají v nastavení.
- **Rozehrané hry:** online hra se po každém kole sama uloží. Tlačítkem „Přerušit“ ji odložíš a později v nastavení dáš „Pokračovat“. Hráči se vrátí na svá místa i s body: stejný telefon automaticky, jiný telefon klepnutím na své jméno.
- **Šablony:** „Uložit jako šablonu“ si zapamatuje počet hráčů, témata, čas a jména pro příští hru.
