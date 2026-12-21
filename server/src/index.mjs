import { createApp } from './handler.mjs';
import { createHttpDb } from './neon-http.mjs';
import { createStore } from './s3.mjs';

const html = '<!doctype html><meta charset="utf-8"><title>Linked</title><p>Linked-Server. App und Webseite: <a href="https://vici-studios.vercel.app/link/">vici-studios.vercel.app/link</a>';
const env = process.env;
const store = env.AWS_ACCESS_KEY_ID && env.AWS_ENDPOINT_URL_S3
  ? createStore({ endpoint: env.AWS_ENDPOINT_URL_S3, region: env.AWS_REGION || 'eu-central-1', accessKeyId: env.AWS_ACCESS_KEY_ID, secretAccessKey: env.AWS_SECRET_ACCESS_KEY, bucket: 'drops' })
  : null;
export default createApp(createHttpDb(env.DATABASE_URL), { html, store });
