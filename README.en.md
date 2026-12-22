<p align="center"><img src="docs/images/icon.svg" width="96" alt="Nortex Ask logo"></p>

<h1 align="center">Nortex Ask</h1>

<p align="center">
  An assistant for Android: pull down the shade, tap a button and ask out loud.<br>
  A short text answer appears on top of any app.
</p>

<p align="center">
  <a href="https://github.com/nortex-labs/nortex-ask/releases/latest"><img src="https://img.shields.io/github/v/release/nortex-labs/nortex-ask" alt="Latest version"></a>
  <a href="LICENSE"><img src="https://img.shields.io/github/license/nortex-labs/nortex-ask" alt="MIT License"></a>
  <img src="https://img.shields.io/badge/platform-Android%208.0%2B-3DDC84" alt="Android 8.0 or later">
</p>

<p align="center"><a href="README.md">Русский</a> · <b>English</b></p>

<p align="center"><img src="docs/images/hero.en.png" width="900" alt="A problem circled on screen, an answer with photos, and the home screen in dark theme"></p>

> [!NOTE]
> The interface is in English and Russian. You can speak English, Russian, Romanian or Ukrainian.

## Download

1. On your phone, open the [latest release](https://github.com/nortex-labs/nortex-ask/releases/latest) and download **NortexAsk-….apk**.
2. Open it and allow installation from your browser. You only do this once.
3. The app is not on Google Play, so Play Protect may warn about an unknown developer.

The app checks for new versions and updates itself without losing your settings.

## Features

- **Short answers.** One or two sentences first, then details, photos and sources. Always text, never read aloud.
- **Fresh facts.** Searches the web for news, prices and weather, and converts prices to your currency.
- **Remembers the conversation.** Ask follow-ups, make an answer shorter or longer, reopen old conversations and keep the good ones in favorites.
- **Sees your screen.** Circle a problem, an object or some text in any app and ask about that piece. Needs Android 12 or later and Nortex Ask set as the default assistant.
- **Photos and text.** Ask about a picture or about text you copied or selected.
- **Phone commands.** Open an app, change the volume or set a timer, without AI.
- **A backup model** finishes the answer when the first one is overloaded or the connection drops.

<p align="center"><img src="docs/images/features.en.png" width="900" alt="The widget and launcher shortcuts, a question about a photo, and settings"></p>

## Quick start

The app guides you through setup. You bring your own free keys:

| Key | What for | Where |
|---|---|---|
| **Gemini**, required | the AI that answers | [aistudio.google.com/apikey](https://aistudio.google.com/apikey) |
| **Exa**, recommended | web search | [dashboard.exa.ai/api-keys](https://dashboard.exa.ai/api-keys) |
| **Groq**, optional | backup AI | [console.groq.com/keys](https://console.groq.com/keys) |

Then allow the microphone, add the **Ask** tile to the shade and enter your city.

<p align="center">
  <img src="docs/images/demo.en.gif" width="260" alt="A question and its answer over the home screen">
  &nbsp;&nbsp;
  <img src="docs/images/circle.en.gif" width="260" alt="A problem circled with a finger and its solution on the card">
</p>

## Good to know

> [!IMPORTANT]
> - **18+ only.** Google and Groq require this for their keys.
> - **AI makes mistakes.** Check sources on health, money and legal matters.
> - **Do not send personal information.** Google and Exa may use your questions to improve their products.
> - **EEA, Switzerland, UK:** the [Gemini terms](https://ai.google.dev/gemini-api/terms) require a paid tier for apps offered to people there.
> - **Google and Groq describe their APIs as developer tools**, not consumer services. The key is yours, and you accept its terms.
> - Gemini is [not available in every country](https://ai.google.dev/gemini-api/docs/available-regions).

## Privacy

No server, no ads, no analytics. Keys are encrypted on your phone and go only to the service they belong to. Conversations stay on your phone. The screen is read only when you circle something. Full list of what goes where: [PRIVACY.md](PRIVACY.md#privacy-policy).

## Requirements

Android 8.0 or later, internet, and the Google app for speech recognition (or choose Gemini recognition in the voice settings).

## Build

```sh
git clone https://github.com/nortex-labs/nortex-ask
cd nortex-ask
./gradlew assembleDebug
```

You need JDK 21 and Android SDK 37.

## License

Code is under [MIT](LICENSE); the font and libraries are under [their own licenses](licenses/README.md). Nortex Ask is not affiliated with or endorsed by Google, Exa, Groq or Openverse.
