# Gen TV OS 0.2.6

Apple's whole customisation comes home: real widgets on the Home Screen, and an AI you
connect yourself — from the phone — that builds widgets from a sentence and your own picture.

## Widgets, on both screens

A shelf of cards now sits between the dock and the grid on the TV, and the same cards live
as tiles on the phone. Clock (ticking every second), weather for your city, Continue
Watching with its artwork, your photos cycling, an RSS news card, a system card — and your
own. One widget is plain data, so a widget made anywhere renders through the same code
everywhere; the shelf takes no space at all while it is empty. Settings › Widgets turns the
shelf on or off, adds the ready kinds, and removes what you no longer want.

## AI Studio: connect any provider

Settings › Artificial Intelligence (mirrored by the phone's AI Studio tab) takes any
OpenAI-compatible API: address, model, key. The key is sealed with the Android Keystore and
never leaves the device except to that provider. Presets for OpenAI, OpenRouter, Groq and a
local Ollama are one tap away, model fields included; "Test connection" proves the three
agree before you rely on them.

## Widgets the AI builds for you

Describe one — "a gold price in black and gold" — and attach a picture of your own, and the
AI answers with the widget itself: title, line, accent colour, and, when it needs live
data, a real free API with the exact path of its values (Open-Meteo, CoinGecko, OpenLibrary,
Wikipedia, RSS). Your picture becomes the widget's picture. Preview it on the phone, add it
here, or send it to the TV — picture bytes included — over the existing companion link. The
TV can ask too: Settings › Widgets › Make a widget with AI.

## Assets

- `gen-tv-os-0.2.6.apk` — Android TV, signed with the Gen release key (SHA-256 certificate
  `ffeae825f0134bee7eff4cda3c8df6b579b4cb3968cde459b5d267b516829be8`)
- `gen-tv-os-phone-0.2.6.apk` — the phone companion, with AI Studio in its dock
