// Avi Bot server (Cloudflare Worker).
// Needs: secret GEMINI_KEY, and a KV namespace bound as LIMIT.
const MODEL = 'gemini-3.5-flash-lite';
const PER_USER = 30;   // questions per person per day
const TOTAL = 400;     // questions per day for everyone

const CORS = {
  'Access-Control-Allow-Origin': '*',
  'Access-Control-Allow-Methods': 'POST, OPTIONS',
  'Access-Control-Allow-Headers': 'Content-Type',
};
const reply = (body, status = 200) =>
  new Response(JSON.stringify(body), { status, headers: { ...CORS, 'Content-Type': 'application/json' } });

export default {
  async fetch(request, env) {
    if (request.method === 'OPTIONS') return new Response(null, { headers: CORS });
    if (request.method !== 'POST') return reply({ error: 'Avi Bot server is running' }, 405);
    if (!env.GEMINI_KEY || !env.LIMIT) return reply({ error: 'Server setup is not finished' }, 500);

    let contents;
    try {
      const raw = await request.text();
      if (raw.length > 12000) return reply({ error: 'Question is too long' }, 413);
      contents = JSON.parse(raw).contents.slice(-13).map((m) => ({
        role: m.role === 'model' ? 'model' : 'user',
        parts: [{ text: String(m.parts[0].text) }],
      }));
    } catch {
      return reply({ error: 'Bad request' }, 400);
    }

    const day = new Date().toISOString().slice(0, 10);
    const userKey = `${day}:${request.headers.get('CF-Connecting-IP')}`;
    const allKey = `${day}:all`;
    const [mine, all] = (await Promise.all([env.LIMIT.get(userKey), env.LIMIT.get(allKey)])).map(Number);
    if (mine >= PER_USER || all >= TOTAL) return reply({ error: 'Today\'s question limit is over. Try tomorrow.' }, 429);
    const opts = { expirationTtl: 172800 };
    await Promise.all([env.LIMIT.put(userKey, String(mine + 1), opts), env.LIMIT.put(allKey, String(all + 1), opts)]);

    const r = await fetch(`https://generativelanguage.googleapis.com/v1beta/models/${MODEL}:generateContent`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', 'x-goog-api-key': env.GEMINI_KEY },
      body: JSON.stringify({
        systemInstruction: { parts: [{ text: "You are Avi Bot in the app Avi's World by Mr King Avi. Reply briefly in the language of the user." }] },
        contents,
        generationConfig: { maxOutputTokens: 1024 },
      }),
    });
    const data = await r.json().catch(() => ({}));
    const text = data.candidates?.[0]?.content?.parts?.map((p) => p.text || '').join('');
    return text ? reply({ text }) : reply({ error: 'AI could not answer now. Try again.' }, 502);
  },
};
