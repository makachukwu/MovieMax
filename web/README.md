# MovieMax Web

A separate React + TypeScript + Vite web client housed in the existing MovieMax repository. The native iOS, iPadOS, macOS and Android TV source remains untouched.

## Local development

```bash
cd web
npm install
npm run dev
```

## Build

```bash
npm run build
```

## TMDB setup

Open MovieMax, choose Settings, and paste a TMDB API Read Access Token. The token is stored in the current browser's local storage for this prototype. Do not use this client-side token approach for a public multi-user production deployment; move credentials behind a server-side endpoint before public launch.

## Vercel

Import this repository into Vercel and set the project Root Directory to `web`. Framework preset: Vite. Build command: `npm run build`. Output directory: `dist`.

## Current scope

- Responsive movie and TV discovery.
- TMDB search and trending catalogue.
- Local watchlist.
- PWA manifest and service worker shell caching.
- Basic browser settings for TMDB credentials.

Playback resolver integration, legal provider/source support, subtitles, and robust offline downloads are not yet ported. The web player must only play or download content from providers that authorize it. Vercel should host the application, not proxy or store movie files.
