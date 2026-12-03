import { createApp } from './handler.mjs';
import { createHttpDb } from './neon-http.mjs';
import html from './html.gen.mjs';

export default createApp(createHttpDb(process.env.DATABASE_URL), { html });
