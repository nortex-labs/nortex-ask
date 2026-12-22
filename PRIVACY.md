# Приватность Nortex Ask

Действует с 22 декабря 2026. [English version below](#privacy-policy).

**Коротко:** у приложения нет своего сервера, рекламы и статистики. Автор не видит ни вопросов, ни ключей. Чтобы ответить, приложение с твоего телефона обращается к сервисам ниже, с твоими личными ключами.

## Что лежит на телефоне

| Что | Сколько |
|---|---|
| Ключи Gemini, Exa и Groq | пока не удалишь. Зашифрованы ключом из Android Keystore |
| Разговоры и твои фото к ним | месяц. В настройках можно выбрать неделю, год или «Не хранить». Избранные лежат, пока не удалишь их сам |
| Настройки, город, коды последних пяти ошибок и место последнего сбоя | пока не сотрёшь |

Всё это не попадает в резервную копию Google. Стереть сразу всё: **Настройки → Данные → Очистить**. Удаление приложения тоже всё стирает.

## Что уходит в интернет

| Кому | Что | Как они этим распоряжаются |
|---|---|---|
| **Google, Gemini API** | вопросы, фото, обведённый кусок экрана, выделенный текст, город, прошлые реплики разговора. Голос, если выбрал распознавание Gemini | на бесплатном тарифе может использовать для улучшения своих продуктов, это могут читать люди. Для жителей ЕЭЗ, Швейцарии и Великобритании не использует. Разговор хранит 1 день, копию для поиска нарушений 55 дней. [Условия](https://ai.google.dev/gemini-api/terms) |
| **Распознавание речи на телефоне**, обычно Google | голос, пока открыта карточка и идёт запись | по правилам этого приложения |
| **Exa** | поисковые запросы, код страны | может использовать, чтобы улучшать и обучать свои модели. [Политика](https://exa.ai/privacy-policy) |
| **Groq**, только если добавил ключ | то же, что Gemini, когда тот не ответил | обычно не хранит, при сбоях и нарушениях до 30 дней. [Данные](https://console.groq.com/docs/your-data) |
| **Openverse и сайты с фото** | что искать, адреса картинок | видят адрес телефона в сети, как любой сайт |
| **Википедия** | о чём нужна статья | видит адрес телефона в сети, как любой сайт. [Политика](https://foundation.wikimedia.org/wiki/Policy:Privacy_policy) |
| **Open-Meteo** | название города, координаты | погода и поиск города |
| **ExchangeRate-API** | код валюты | курсы |
| **GitHub** | вопрос о последней версии | раз в день, выключается в разделе «Обновление» |

Личное, тайное и чужое в вопросы не пиши.

## Разрешения

- **Микрофон**: только пока открыта карточка с вопросом.
- **Экран**: только если выбрал Nortex Ask помощником, и только в момент, когда обводишь. Уходит обведённый кусок, а не весь снимок.
- **Поверх других приложений**: только для «Волны», если включил её сам.
- **Установка приложений**: только для обновления, файл проверяется по контрольной сумме и подписи.
- Камеру открывает сам телефон, отдельного доступа к ней приложение не просит. Список приложений нужен для команды «открой…» и никуда не уходит.

## Сообщение о проблеме

Приложение ничего не отправляет само. В «Сообщить о проблеме» виден весь текст: версия, модель телефона, какие ключи есть (не сами ключи), настройки голоса и волны, коды ошибок. Куда его отправить, решаешь ты.

## Возраст и связь

Приложение для людей от 18 лет. Вопросы: [обращения на GitHub](https://github.com/nortex-labs/nortex-ask/issues).

---

# Privacy policy

Effective December 22, 2026.

**In short:** the app has no server, ads or analytics. The author never sees your questions or keys. To answer, the app contacts the services below directly from your phone, using your own API keys.

**Stored on your phone:** API keys (encrypted with Android Keystore), conversations and attached photos (one month by default; a week, a year or never, as you choose; favorites stay until you delete them), settings, your city, and codes of the last five errors. None of it goes to Google backup. Erase everything in **Settings → Data → Erase** or by uninstalling.

**Sent over the internet:**

- **Google Gemini API:** questions, photos, the piece of the screen you circle, selected text, city and earlier messages of the conversation; voice, if you choose Gemini speech recognition. On the free tier Google may use this to improve its products, and human reviewers may read it. This does not apply to users in the EEA, Switzerland and the UK. Conversations are kept for 1 day, and a copy for abuse monitoring for 55 days. [Terms](https://ai.google.dev/gemini-api/terms)
- **Your phone's speech recognition**, usually Google: voice while recording.
- **Exa:** search queries and country code. Exa may use them to improve and train its models. [Policy](https://exa.ai/privacy-policy)
- **Groq**, only if you add a key: the same data as Gemini, when Gemini fails. [Data](https://console.groq.com/docs/your-data)
- **Openverse and image sites:** image queries and image addresses. **Wikipedia:** the topic to look up. **Open-Meteo:** city name and coordinates. **ExchangeRate-API:** currency code. **GitHub:** a daily check for a new version, which can be turned off.

**Screen:** read only if you make Nortex Ask your default assistant, and only at the moment you circle something. The circled piece is sent, not the whole screenshot.

Do not send personal, sensitive or confidential information.

**Problem reports** are never sent automatically: you see the full text and choose where to send it.

The app is for people aged 18 and over. Contact: [GitHub issues](https://github.com/nortex-labs/nortex-ask/issues).
