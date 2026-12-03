import { createApp } from './handler.mjs';
import { createHttpDb } from './neon-http.mjs';

const html = '<!doctype html><meta charset="utf-8"><title>Link</title><p>Link-Server. App und Webseite: <a href="https://vici-studios.vercel.app/link/">vici-studios.vercel.app/link</a>';
export default createApp(createHttpDb(process.env.DATABASE_URL), { html });
