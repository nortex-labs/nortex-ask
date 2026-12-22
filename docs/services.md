# Внешние сервисы (проверено 2026-12-22)

Лимиты меняются часто. Перед выпуском проверить заново.

| Сервис | Зачем | Бесплатно | Важно |
|---|---|---|---|
| Gemini, Interactions API | ответы | около 500 запросов в день на модель. Google цифру не публикует, но в ноябре 2026 его же ошибка показала «limit 500» для `gemini-3.5-flash-lite` ([форум](https://discuss.ai.google.dev/t/197849)). Для `gemini-3.1-flash-lite` не подтверждено | Лимит на проект, а не на ключ, обновляется в полночь по Калифорнии. Поиск Google на бесплатном тарифе недоступен для обеих моделей. Вопрос с поиском тратит 1–2 запроса |
| Gemini Transcribe 1 (`gemini-transcribe-1`) | запасной вариант расшифровки речи | 300 запросов в день, 30 в минуту, 100 тыс. токенов в минуту (по документации) | ещё не пробовали. Запись голоса уйдёт в Google. Вышла 2026-12-10, дата отключения не объявлена |
| Groq | запасная нейросеть, ключ по желанию | на каждую модель 100 запросов и 200 тыс. токенов в день, 10 запросов и 8 тыс. токенов в минуту | первой отвечает `qwen/qwen3.8-27b` (видит фото), второй `openai/gpt-oss-120b`. Вопрос с поиском тратит больше одного запроса. Зовём, только когда обе модели Gemini не ответили |
| GitHub Releases | обновление приложения | без ключа, 60 запросов в час на IP | спрашиваем раз в день, при выборе «никогда» не спрашиваем. Без контрольной суммы не ставим |
| Exa, тип `lite` | поиск | 10 $ в месяц, это до 2500 поисков. Остаток не копится, обновление 1-го числа. Новичку ещё 10 $ один раз | Карта не нужна, но в списке ошибок Exa есть аккаунты, которым бесплатный объём дают после проверки карты. `lite` отклоняет лишние параметры, `userLocation` (код страны) принимает. 402 = объём закончился, 429 = слишком часто |
| Openverse | фото | 10 поисков в день и 5 запросов в час на IP без ключа, до 20 фото за поиск (числа из открытого кода Openverse, на рабочем сервере могут отличаться) | дальше берём картинки со страниц Exa. Обязательны надпись про Openverse и подпись автора, см. ниже |
| Википедия | факты: люди, места, история, наука | без ключа, поиск Exa не тратит | выключена вместе с поиском, когда выбрано «Никогда» |
| Open-Meteo | погода, город → страна | без ключа, некоммерчески: до 10 000 запросов в день, 5000 в час, 600 в минуту | нужна ссылка рядом с погодой (CC BY 4.0). В ответе геокодера есть `country_code` |
| open.er-api.com | курсы, пересчёт цен | без ключа. Раз в час и реже лимита не будет, иначе 429 на 20 минут | нужна ссылка на источник: она в карточке и в настройках. Курс обновляется раз в сутки, держим его в памяти 6 часов. Раздавать курсы дальше нельзя |

- Документация Gemini текстом: `https://aistudio.google.com/docs/<страница>.md` (`interactions`, `function-calling`, `api-errors`), список страниц: `https://aistudio.google.com/llms.txt`. Старые адреса `ai.google.dev/gemini-api/...` ведут туда же. Схема Exa: `https://exa.ai/docs/exa-spec.yaml`.
- Где брать ключи: Gemini `https://aistudio.google.com/apikey`, Exa `https://dashboard.exa.ai/api-keys`, Groq `https://console.groq.com/keys`. Карта для бесплатного тарифа не нужна ни у одного (у Exa с оговоркой выше).
- Ключ Gemini: новый начинает работать не сразу, до минуты возможна ошибка 401. Часть бесплатных проектов Google просит подтвердить телефоном (QR-код, Android с сервисами Google без root или iPhone), до этого 403 `FREE_TIER_VERIFICATION_REQUIRED`: `https://aistudio.google.com/docs/verification`. С 1.0 приложение говорит о каждом случае отдельно.
- Модели: `gemini-3.5-flash-lite` (дата отключения не объявлена), запасная `gemini-3.1-flash-lite` (не раньше 2027-05-07, замена `gemini-3.5-flash-lite`). Обе есть на бесплатном тарифе. У Groq обе модели к отключению не объявлены, но `qwen/qwen3.8-27b` в статусе preview: её могут убрать без долгого предупреждения.
- Фото в Interactions API: в `content` рядом с текстом кладём `{"type":"image","data":"<base64>","mime_type":"image/jpeg"}`, перед вопросом. Весь запрос до 20 МБ. Мы шлём до 1600 точек по длинной стороне, обычно 100–400 КБ. Уточнения по `previous_interaction_id` помнят фото сами. Проверено по документации и на поддельном сервере.
- Ошибки Gemini приходят в двух видах: `code` словом или `code` числом плюс `status`. Оба разбирает `toApiError`, а `Exception.trouble` делит их на понятные причины. Поток без события `interaction.completed` считаем обрывом.
- Википедия (`https://<язык>.wikipedia.org/w/api.php`): без ключа. Просит называть себя в User-Agent и дать адрес для связи, у нас это адрес репозитория. Иначе может ответить 403, обходить блокировку нельзя. Текст статей под CC BY-SA, поэтому ссылка на статью всегда есть в источниках.

## Правила сервисов

Условия Gemini: `https://ai.google.dev/gemini-api/terms`, действуют с 2026-03-23.

- **Gemini, возраст 18+.** Касается и ключа, и самого приложения: "You must be 18 years of age or older to use the APIs. You also will not use the Services as part of a website, application, or other service […] that is directed towards or is likely to be accessed by individuals under the age of 18."
- **Gemini, ЕЭЗ, Швейцария, Великобритания.** "You may use only Paid Services when making API Clients available to users in the European Economic Area, Switzerland, or the United Kingdom." Румыния в ЕС, Молдова и Украина нет. Исключения для приложений с личными ключами в тексте нет. При этом сам бесплатный тариф там работает: в вопросах и ответах Google на "Can I use the Gemini API for free in EEA (including EU), the UK, and CH?" стоит "Yes" (`https://aistudio.google.com/docs/billing`). Как это сочетается с личным ключом, Google не поясняет. Осторожное чтение: в Румынии нужен ключ с платным тарифом.
- **Gemini, не для бытового использования.** "Use of Google AI Studio and Gemini API is for developers building with Google AI models for professional or business purposes, not for consumer use." Раньше здесь не было записано. Личный ключ этого не снимает.
- **Gemini, страны.** Румыния, Молдова и Украина в списке доступных. России и Беларуси в нём нет, а давать приложение можно только в странах из списка: `https://ai.google.dev/gemini-api/docs/available-regions`.
- **Gemini, данные на бесплатном тарифе.** Вопросы и ответы идут на улучшение продуктов Google, их могут читать люди: "human reviewers may read, annotate, and process your API input and output", "Do not submit sensitive, confidential, or personal information to the Unpaid Services." Для людей в ЕЭЗ, Швейцарии и Великобритании действуют правила платного тарифа даже на бесплатном: на улучшение продуктов данные не идут.
- **Gemini, хранение.** Разговор для уточнений: 1 день на бесплатном тарифе, 55 дней на платном (`https://aistudio.google.com/docs/interactions-overview`). Отдельно для поиска нарушений: "Google retains the following data for fifty-five (55) days", это вопросы, контекст и ответы (`https://aistudio.google.com/docs/usage-policies`). `store=false` убирает только первое.
- **Google, общие условия API** (`https://developers.google.com/terms`): "You will provide and adhere to a privacy policy for your API Client", "Developer credentials may not be embedded in open source projects."
- **Google, запрещённое использование**: новая редакция с 2027-01-05, для нас существенных отличий не нашли: `https://policies.google.com/terms/generative-ai/use-policy/update`.
- **Groq** (`https://console.groq.com/docs/legal/services-agreement`): "You must be 18 years of age or older to access or use the Cloud Services", и тоже "not for consumer use". Вопросы по умолчанию не хранит, при сбоях и нарушениях до 30 дней, в США (`https://console.groq.com/docs/your-data`).
- **Exa** (`https://exa.ai/privacy-policy`): "Query Data is used to improve our products and technology, including by training and fine-tuning models", личное в поиск писать нельзя. Срок хранения не указан, без хранения только на платных тарифах. Возраст: "not intended for children", числа 18 нет.
- **Openverse** (`https://docs.openverse.org/terms_of_service.html`): "you must prominently indicate that it was made using Openverse but is not endorsed or certified by Openverse", и "proper attribution to CC-licensed works". С 1.0 под фото подписаны автор и лицензия, а оговорка про Openverse стоит в разделе «Данные» и в `licenses/README.md`.
- **Open-Meteo** (`https://open-meteo.com/en/terms`, `https://open-meteo.com/en/licence`): бесплатно для приложений без подписок и рекламы, пожертвования разрешены. "You must include a link next to any location Open-Meteo data are displayed". Города из GeoNames (CC BY).
- **ExchangeRate-API** (`https://www.exchangerate-api.com/docs/free`): "We require attribution on the pages you're using these rates", текст ссылки "Rates By Exchange Rate API".

## Проверить не удалось

- Точный дневной лимит Gemini: виден только в своём аккаунте, `https://aistudio.google.com/rate-limit`.
- К какому тарифу Groq относится таблица лимитов: в тексте написано Developer, но числа намного ниже, чем у Developer на странице моделей. Считаем их бесплатными. Точные в аккаунте: `https://console.groq.com/settings/limits`.
- Рабочие лимиты Openverse: сервер на запрос с компьютера ответил 403 (защита от ботов), с телефона не проверяли.
- Срок хранения запросов у Exa.
