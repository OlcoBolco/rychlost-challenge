# Kdy to bylo? – Android aplikace

Aplikace obsahuje celou hru i server pro online mód. Termux není potřeba.

**Stažení:** https://github.com/OlcoBolco/rychlost-challenge/releases/download/kdy-to-bylo-android/kdy-to-bylo.apk

1. Otevři odkaz v telefonu a stáhni `kdy-to-bylo.apk`.
2. Otevři stažený soubor a nainstaluj ho. Telefon se zeptá, jestli povolit instalaci z prohlížeče: povol.
3. Spusť aplikaci **Kdy to bylo?**, zvol **Online** a potom **Otevřít online hru**.
4. Hráči ve stejné Wi-Fi (nebo na hotspotu z tvého telefonu) naskenují QR kód.

Aplikaci nech během hry otevřenou. APK sestavuje GitHub Actions (`.github/workflows/android.yml`) po každé změně ve složce `kdy-to-bylo/`. Nová verze se nainstaluje přes starou a hry zůstanou uložené.
