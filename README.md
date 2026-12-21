# MyFisrtAI

Telegram AI assistant running on Cloudflare Workers.

## Stack

- Cloudflare Workers
- Google Gemini API (model: `gemini-2.5-flash`)
- Cloudflare D1 for chat history
- Workers AI document conversion
- Telegram Bot API
- Parallel AI web search

## Required Cloudflare bindings

| Name | Type | Purpose |
| --- | --- | --- |
| `API_TOKEN` | Secret | Google Gemini API key |
| `BOT_TOKEN` | Secret | Telegram bot token |
| `AI` | Workers AI | Document conversion |
| `DB` | D1 | Chat history database |

Set secrets using Wrangler:

```bash
npx wrangler secret put API_TOKEN
npx wrangler secret put BOT_TOKEN
```

Deploy with:

```bash
npx wrangler deploy
```

Never commit API keys, Telegram tokens, or local `.dev.vars` files.
