// Sestaví jeden soubor dist/kdy-to-bylo-server.js, který obsahuje server i všechny stránky.
// Spuštění: node build.js
'use strict';
const fs = require('fs'), path = require('path');
const files = ['host.html', 'hrac.html', 'styl.css', 'vendor/qrcode.js', '../udalosti.js', '../obrazky.js', '../index.html'];
const assets = Object.fromEntries(files.map(f => [f, fs.readFileSync(path.join(__dirname, f), 'utf8')]));
let src = fs.readFileSync(path.join(__dirname, 'server.js'), 'utf8');
if (!src.includes('/*ASSETS*/null')) throw new Error('V server.js chybí značka /*ASSETS*/null');
src = src.replace('/*ASSETS*/null', () => JSON.stringify(assets));
fs.mkdirSync(path.join(__dirname, 'dist'), { recursive: true });
const out = path.join(__dirname, 'dist', 'kdy-to-bylo-server.js');
fs.writeFileSync(out, src);
console.log('Hotovo:', out, Math.round(src.length / 1024) + ' kB');
