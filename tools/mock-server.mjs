// Поддельные Gemini, Exa и остальные сервисы для проверки без настоящих ключей: node tools/mock-server.mjs
// Сценарии включаются словом в вопросе:
//   обрыв      ответ обрывается на полуслове, запасная модель дописывает
//   связь      соединение рвётся посреди ответа, следующая попытка удачная
//   перегруз   первая модель отвечает 503
//   совсем     обе модели отвечают 503, с ключом Groq отвечает он
//   никто      не отвечает ни Gemini, ни Groq
//   минута     обе модели отвечают 429 за минуту
//   странно    обе модели отвечают незнакомой ошибкой: под ней «Сообщить о проблеме»
//   проверка   Google просит подтвердить проект телефоном
//   лимит      первая модель исчерпала день
//   молчит     первая модель не отвечает 10 секунд
//   медленно   поиск висит 8 секунд
//   список     вложенные списки и номера больше десяти
//   поздно     с капибарой: фото находятся через 5 секунд, когда текст уже читают
//   пусто      с капибарой: фото не нашлись совсем
//   вики       модель смотрит в Википедию
//   забыл      сервер не помнит прошлый разговор, приложение должно прислать его заново
// С фото отвечает про кружку, помнит его в уточнениях. PHOTO_OUT=папка: складывает присланные фото туда
//   GTA, погода, капибара, PlayStation, самка — обычные ответы
// Длину ответа, фото и поиск берёт из инструкции в запросе, то есть из настроек приложения.
// Обновление: UPDATE=новая (по умолчанию), та же, битая, чужая, безсуммы, старая, нет. APK=файл: что отдавать. Меняется на ходу: /update?новая
// Снимки для README: DEMO=папка с a.jpg и b.jpg (фото из общественного достояния) и photos.json с авторами по порядку.
//   С ними «Реши» и «Solve it» решают задачу про гипотенузу, а на английский вопрос ответ английский
// Журнал: по строке на запрос в консоли и на /log, запросы целиком на /log?full
import http from 'node:http';
import { deflateSync, crc32 } from 'node:zlib';
import { createHash } from 'node:crypto';
import { readFileSync, writeFileSync } from 'node:fs';
const wait = ms => new Promise(r => setTimeout(r, ms));
const log = [];
let n = 0;
let update = process.env.UPDATE ?? 'новая';
const demo = process.env.DEMO, authors = demo ? JSON.parse(readFileSync(`${demo}/photos.json`, 'utf8')) : [];
const NOTES = '## Новое\n- История разговоров с поиском\n- «Спросить» в меню выделенного текста\n\n## Исправлено\n- Волна больше не пропадает после долгой блокировки\n\n## Важно\nКлючи и настройки останутся.';
const seen = {};
/** Разговоры, в которых сервер видел фото. */
const withPhoto = new Set();
/** Разговоры на английском. */
const english = new Set();
const jpegSize = b => { for (let i = 2; i < b.length;) { const m = b[i + 1], l = b.readUInt16BE(i + 2); if (m >= 0xc0 && m <= 0xc3) return `${b.readUInt16BE(i + 7)}×${b.readUInt16BE(i + 5)}`; i += 2 + l; } };
/** Одна строка о том, что пришло. */
const note = line => { log.push({ at: new Date().toISOString().slice(11, 23), ...line }); console.log(JSON.stringify(line)); };

const TEXT = {
  capy: 'Капибара — самый крупный грызун в мире, похожа на огромную морскую свинку без хвоста [1].\n\nЖивёт в Южной Америке, почти всегда **рядом с водой**.\n\n## Как выглядит\n- Длина до 135 см, рост до 60 см\n- Вес обычно 35–66 кг [1]\n- Шерсть грубая, рыже-бурая\n- Между пальцами небольшие перепонки\n\n## Характер\nСпокойная и общительная, живёт группами по 10–20 особей. Уживается с птицами и обезьянами.',
  gta: 'GTA VI уже вышла на PlayStation 5 и Xbox Series, версии для ПК пока нет [1].\n\nИздатель не назвал дату для компьютеров [2]. Раньше серия приходила на ПК **через год-полтора** после консолей.',
  weather: 'Завтра в Кишинёве дождь и до 11 градусов, возьми зонт [1].',
  short: 'Вес взрослой самки чуть больше: до 66 кг.',
  calc: '17 % от 2400 — это 408.',
  long: 'Капибара — самый крупный грызун в мире, похожа на огромную морскую свинку без хвоста [1].\n\nЖивёт в Южной Америке: от Панамы до севера Аргентины. Почти всегда держится **рядом с водой**, потому что в ней она прячется от хищников и спасается от жары.\n\n## Как выглядит\n- Размер\n  - длина до 135 см\n  - рост в холке до 60 см, а весит взрослое животное обычно 35–66 кг, самки чуть тяжелее самцов [1]\n- Шерсть грубая, рыже-бурая, без подшёрстка\n- Между пальцами небольшие перепонки\n\n## Чем питается\nЕст траву, водные растения и кору. Зубы растут всю жизнь, поэтому грубая пища ей даже полезна: она их стачивает. В сухой сезон, когда травы мало, капибара переходит на дыни, тыквы и тростник, а иногда заходит на поля.\n\n## Характер\nСпокойная и общительная, живёт группами по 10–20 особей, а в засуху у воды собирается до сотни. Группой руководит самый крупный самец. Капибары уживаются с птицами и обезьянами: те сидят у них на спине и выбирают насекомых.\n\n## Можно ли держать дома\nВ некоторых странах можно, но это непросто:\n1. Нужна компания, одна капибара тоскует.\n2. Нужен водоём, в котором можно нырять.\n3. Нужен большой участок с травой.\n\nЖивёт капибара 8–10 лет в природе и до 12 лет в зоопарке. Главные враги — ягуар, кайман и анаконда, детёнышей ловят ещё и крупные птицы.',
  list: 'Собери вещи за вечер, а документы проверь отдельно.\n\n## Что взять\n- Документы\n  - паспорт и его копия, лучше ещё и фотография в телефоне на случай, если бумаги потеряются\n  - билеты\n    - туда\n    - обратно\n- Аптечка\n\n  Лекарства от простуды и пластырь, остальное продаётся на месте.\n- Зарядка\n\n## По порядку\n1. Проверь срок паспорта\n   - нужен запас в полгода\n2. Купи билеты\n3. Забронируй жильё\n4. Оформи страховку\n5. Предупреди банк\n6. Скачай карты\n7. Собери чемодан\n8. Полей цветы\n9. Отдай ключи соседям\n10. Проверь погоду и возьми одежду, которая подходит, а ещё одну тёплую вещь на всякий случай\n11. Закажи такси\n12. Выключи свет\n\n---\n\nВыезжай за три часа до вылета.',
  mug: 'Это эмалированная кружка с синей волной, объём около 400 мл.\n\nТакие берут в походы: **не бьётся** и греется прямо на огне. В микроволновку её ставить нельзя.',
  demoPhoto: 'Это капибары, самые крупные грызуны в мире.\n\nОтдыхают на берегу: у воды им безопаснее, при опасности они **сразу ныряют**. Взрослая весит 35–66 кг.',
  demoTask: 'Гипотенуза равна 10 см.\n\nПо теореме Пифагора квадрат гипотенузы равен сумме квадратов катетов.\n\n- 6² + 8² = 36 + 64 = 100\n- √100 = **10 см**',
  capyEn: 'The capybara is the largest rodent in the world. It looks like a huge guinea pig with no tail [1].\n\nIt lives in South America, almost always **near water**.\n\n## Looks\n- Up to 135 cm long and 60 cm tall\n- Usually weighs 35–66 kg [1]\n- Coarse, reddish-brown fur\n- Slightly webbed toes\n\n## Character\nCalm and social, lives in groups of 10–20. Gets along with birds and monkeys.',
  demoPhotoEn: 'These are capybaras, the largest rodents in the world.\n\nThey are resting on the bank. Water keeps them safe: when in danger they **dive right in**. An adult weighs 35–66 kg.',
  demoTaskEn: 'The hypotenuse is 10 cm.\n\nBy the Pythagorean theorem, its square equals the sum of the squares of the legs.\n\n- 6² + 8² = 36 + 64 = 100\n- √100 = **10 cm**',
  weatherEn: 'Rain tomorrow in Chisinau, up to 11 degrees. Take an umbrella [1].',
  calcEn: '17% of 2400 is 408.',
  mugText: 'На кружке написано: «Доброе утро, море».\n\nНиже мелко: «Мыть вручную».',
  mugPrice: 'Такая кружка стоит около 180 MDL [1].',
  groq: 'Небо синее из-за рассеяния света: короткие синие волны воздух разбрасывает сильнее красных.\n\nЭто ответила **запасная** нейросеть.',
  shorter: 'Синий свет рассеивается в воздухе сильнее, поэтому небо синее.',
  quoteExplain: 'Текст о том, что договор можно расторгнуть за 30 дней.\n\nПроще говоря: предупреди письменно **за месяц**, и платить дальше не нужно.',
  quoteTranslate: 'The contract may be terminated with 30 days notice.',
  quoteShort: 'Договор расторгают письмом за 30 дней.',
  mugMore: 'Да, та же кружка: ручка у неё тоже эмалированная.',
  noPhoto: 'Фото выключены в настройках. Капибара похожа на огромную морскую свинку без хвоста.',
  whole: 'Небо синее, потому что воздух сильнее рассеивает короткие синие волны света, чем длинные красные.\n\nНа закате свет проходит более толстый слой воздуха. Синее рассеивается по пути, и до глаз доходят **красные и оранжевые** лучи.',
};

function sse(res) {
  res.writeHead(200, { 'content-type': 'text/event-stream' });
  return o => res.write(o === '[DONE]' ? 'event: done\ndata: [DONE]\n\n' : `event: ${o.event_type}\ndata: ${JSON.stringify(o)}\n\n`);
}
async function text(send, t, share = 1) {
  await wait(350);
  const all = t.match(/[\s\S]{1,14}/g);
  const parts = all.slice(0, Math.ceil(all.length * share));
  send({ index: 1, step: { type: 'model_output', content: [{ type: 'text', text: parts[0] }] }, event_type: 'step.start' });
  for (const p of parts.slice(1)) { await wait(35); send({ index: 1, delta: { type: 'text', text: p }, event_type: 'step.delta' }); }
}
/** Что приложение велело модели: настройки видны только из инструкции и списка инструментов. */
function wishes(body) {
  const sys = body.system_instruction ?? '', input = JSON.stringify(body.input ?? '');
  const tools = (body.tools ?? []).map(t => t.name);
  return {
    length: /Только один абзац/.test(sys) ? 'коротко' : /250–400 слов/.test(sys) ? 'подробно' : 'обычно',
    search: /Поиск по интернету выключен/.test(sys) ? 'никогда' : /всегда искать/.test(sys) ? 'всегда' : tools.includes('web_search') ? 'сам решает' : 'нет ключа',
    tools,
    found: /<результаты_поиска>/.test(input) ? 'приложено к вопросу' : /call_web_search/.test(input) ? 'по просьбе модели' : 'не искали',
  };
}
const fit = (t, length, long = t) => length === 'коротко' ? t.split('\n\n')[0] : length === 'подробно' ? long : t;
const call = (send, i, name, args) => {
  send({ index: i, step: { id: `call_${name}`, type: 'function_call', name, signature: 'x', arguments: {} }, event_type: 'step.start' });
  send({ index: i, delta: { type: 'arguments_delta', arguments: JSON.stringify(args) }, event_type: 'step.delta' });
  send({ index: i, event_type: 'step.stop' });
};

/** Одноцветная картинка 480×320. */
function png(seed) {
  const chunk = (type, data) => {
    const body = Buffer.concat([Buffer.from(type), data]);
    const len = Buffer.alloc(4), crc = Buffer.alloc(4);
    len.writeUInt32BE(data.length); crc.writeUInt32BE(crc32(body));
    return Buffer.concat([len, body, crc]);
  };
  const head = Buffer.alloc(13); head.writeUInt32BE(480, 0); head.writeUInt32BE(320, 4); head[8] = 8; head[9] = 2;
  const rgb = [90 + seed * 53 % 140, 90 + seed * 97 % 140, 90 + seed * 151 % 140];
  const row = Buffer.from([0, ...Array(480).fill(rgb).flat()]);
  return Buffer.concat([Buffer.from([137, 80, 78, 71, 13, 10, 26, 10]), chunk('IHDR', head), chunk('IDAT', deflateSync(Buffer.concat(Array(320).fill(row)))), chunk('IEND', Buffer.alloc(0))]);
}

http.createServer(async (req, res) => {
  let raw = ''; for await (const c of req) raw += c;
  if (req.url.startsWith('/log')) return res.writeHead(200, { 'content-type': 'application/json; charset=utf-8' }).end(JSON.stringify(req.url.includes('full') ? log : log.map(({ body, ...l }) => l), null, 1));
  if (req.method === 'HEAD') return res.writeHead(404).end();
  const json = o => { res.writeHead(200, { 'content-type': 'application/json' }); res.end(JSON.stringify(o)); };
  const url = new URL(req.url, 'http://mock');

  if (demo && url.pathname.startsWith('/img/')) return res.writeHead(200, { 'content-type': 'image/jpeg' }).end(readFileSync(`${demo}/${url.pathname.endsWith('1') ? 'a' : 'b'}.jpg`));
  if (demo && url.pathname.startsWith('/photos/')) return json({ results: authors.map((creator, i) => ({ width: 960, title: 'Капибара', thumbnail: `http://10.0.2.2:8787/img/${i + 1}`, foreign_landing_url: 'https://www.example.com', creator, license: 'pdm', license_version: '1.0' })) });
  if (url.pathname.startsWith('/img/')) { const i = Number(url.pathname.slice(5)); return i === 2 ? res.writeHead(403).end() : res.writeHead(200, { 'content-type': 'image/png' }).end(png(i)); }
  if (url.pathname.startsWith('/geo/')) {
    const typed = url.searchParams.get('name') ?? '', name = demo && /^chisinau$/i.test(typed) && url.searchParams.get('language') === 'ru' ? 'Кишинёв' : typed;
    if (/ъъ/.test(name)) return json({});
    const uk = /киев|одесс|львов/i.test(name);
    return json({ results: [{ name, latitude: 47, longitude: 28.8, country: uk ? 'Украина' : 'Молдова', country_code: uk ? 'UA' : 'MD' }] });
  }
  if (url.pathname.startsWith('/rates/')) {
    const usd = { USD: 1, EUR: 0.86, MDL: 17, RUB: 80, UAH: 42, RON: 4.4, GBP: 0.75, PLN: 3.7 };
    const base = url.pathname.split('/').pop();
    if (!usd[base]) return res.writeHead(404).end('{}');
    return json({ time_last_update_utc: 'Mon, 21 Dec 2026 00:00:01 +0000', rates: Object.fromEntries(Object.entries(usd).map(([k, v]) => [k, v / usd[base]])) });
  }
  if (url.pathname.startsWith('/photos/')) {
    const q = url.searchParams.get('q') ?? '';
    note({ what: 'фото Openverse', query: q });
    if (/late/.test(q)) await wait(5000);
    return json({ results: /none/.test(q) ? [] : Array.from({ length: 7 }, (_, i) => ({ width: 800, title: `Фото ${i + 1}`, thumbnail: `http://10.0.2.2:8787/img/${i + 1}`, foreign_landing_url: `https://www.example.com/photo/${i + 1}`, creator: `Автор ${i + 1}`, license: ['by-sa', 'cc0', 'by'][i % 3], license_version: '4.0' })) });
  }
  if (url.pathname.startsWith('/wiki/')) {
    note({ what: 'Википедия', query: url.searchParams.get('gsrsearch'), agent: req.headers['user-agent'] });
    return json({ query: { pages: [{ index: 2, title: 'Гималаи', extract: 'Горная система.', fullurl: 'https://ru.wikipedia.org/wiki/2' }, { index: 1, title: 'Джомолунгма', extract: 'Эвере́ст, высочайшая вершина Земли, 8848,86 м.', fullurl: 'https://ru.wikipedia.org/wiki/1' }] } });
  }
  if (url.pathname.startsWith('/weather/')) {
    const five = v => Array(5).fill(v);
    return json({ current: { temperature_2m: 6, apparent_temperature: 3, weather_code: 61, wind_speed_10m: 4, relative_humidity_2m: 80 },
      daily: { time: [1, 2, 3, 4, 5].map(d => `2026-12-2${d}`), temperature_2m_min: five(4), temperature_2m_max: five(11), weather_code: five(61), precipitation_probability_max: five(90) } });
  }

  if (url.pathname === '/update') { update = decodeURIComponent(url.search.slice(1)) || update; return res.end(update); }
  if (url.pathname.startsWith('/github/')) {
    note({ what: 'GitHub', update });
    if (update === 'нет') return res.writeHead(404).end('{"message":"Not Found"}');
    const file = process.env.APK ? readFileSync(process.env.APK) : Buffer.from('это не приложение'.repeat(20000));
    const sum = createHash('sha256').update(file).digest('hex');
    return json({ tag_name: update === 'та же' ? 'v0.5' : 'v9.0', body: NOTES, assets: [{ name: 'NortexAsk-9.0.apk', size: file.length, browser_download_url: `http://10.0.2.2:8787/apk/v9.0/NortexAsk-9.0.apk`,
      ...(update === 'безсуммы' ? {} : { digest: 'sha256:' + (update === 'битая' ? '0'.repeat(64) : sum) }) }] });
  }
  if (url.pathname.startsWith('/apk/')) {
    const file = process.env.APK ? readFileSync(process.env.APK) : Buffer.from('это не приложение'.repeat(20000));
    res.writeHead(200, { 'content-type': 'application/vnd.android.package-archive', 'content-length': file.length });
    for (let i = 0; i < file.length; i += 200_000) { if (!res.write(file.subarray(i, i + 200_000))) await new Promise(r => res.once('drain', r)); await wait(120); }
    return res.end();
  }
  const key = req.headers['x-goog-api-key'] ?? req.headers['x-api-key'] ?? req.headers.authorization?.replace('Bearer ', '') ?? '';
  const fail = (s, code, message) => { res.writeHead(s, { 'content-type': 'application/json' }); res.end(JSON.stringify({ error: { code, message } })); };
  const body = raw ? JSON.parse(raw) : {};
  if (/interactions/.test(req.url) && body.system_instruction) {
    const last = body.input?.at(-1), said = last?.content?.find(c => c.type === 'text')?.text?.split('\n\n<результаты_поиска>')[0];
    const image = last?.content?.find(c => c.type === 'image'), jpeg = image && Buffer.from(image.data, 'base64');
    if (jpeg && process.env.PHOTO_OUT) writeFileSync(`${process.env.PHOTO_OUT}/sent-${log.length}.jpg`, jpeg);
    if (image) image.data = image.data.slice(0, 20) + '…';
    note({ what: 'Gemini', model: body.model, ...(jpeg ? { photo: `${jpegSize(jpeg)}, ${Math.round(jpeg.length / 1024)} КБ, ${image.mime_type}` } : {}), question: said ?? `итог ${body.input?.map(i => i.name)}`, ...wishes(body), body });
  } else if (/exa/.test(req.url)) note({ what: 'поиск Exa', query: body.query, body });
  else if (/groq.*completions/.test(req.url)) note({ what: 'Groq', model: body.model, messages: body.messages?.length, roles: body.messages?.map(m => m.role).join(' '), photo: /image_url/.test(raw), body });
  else note({ what: req.url, body });
  if (!key.startsWith('test')) return fail(401, 'authentication', 'API key not valid. Please pass a valid API key.');
  if (req.url.startsWith('/gemini/v1beta/models')) return res.end('{"models":[]}');
  if (req.url.startsWith('/groq/openai/v1/models')) return json({ object: 'list', data: [] });
  if (req.url.startsWith('/groq/')) {
    if (/никто/.test(raw)) return fail(429, 'rate_limit_exceeded', 'Rate limit reached on tokens per minute (TPM)');
    res.writeHead(200, { 'content-type': 'text/event-stream' });
    const send = o => res.write(`data: ${typeof o === 'string' ? o : JSON.stringify(o)}\n\n`);
    const delta = (d, finish_reason = null) => send({ id: 'chatcmpl', object: 'chat.completion.chunk', model: body.model, choices: [{ index: 0, delta: d, finish_reason }] });
    await wait(200);
    const said = JSON.stringify(body.messages.filter(m => m.role === 'user').at(-1)?.content ?? '');
    if (/погод/i.test(said) && !/"role":"tool"/.test(raw)) {
      delta({ role: 'assistant', content: null, tool_calls: [{ index: 0, id: 'call_1', type: 'function', function: { name: 'weather', arguments: '{"place":"Кишинёв"}' } }] });
      delta({}, 'tool_calls');
    } else {
      const t = /"role":"tool"/.test(raw) ? TEXT.weather : /image_url/.test(said) ? TEXT.mug : TEXT.groq;
      for (const p of t.match(/[\s\S]{1,14}/g)) { delta({ content: p }); await wait(25); }
      delta({}, 'stop');
    }
    send('[DONE]'); return res.end();
  }
  if (req.url.startsWith('/exa/search')) {
    await wait(/медленно/.test(body.query) ? 8000 : 280);
    if (/PlayStation/i.test(body.query)) return json({ results: [
      { title: 'PS5 Pro price', url: 'https://www.example.com/ps5', publishedDate: '2026-12-10T00:00:00.000Z', highlights: ['PlayStation 5 Pro costs $749.99 in the US.', 'In Europe it is €799,99.'] },
      { title: 'Магазин', url: 'https://shop.example.md/ps5', highlights: ['PlayStation 5 Pro, цена 15 999 MDL, в наличии.'] }] });
    return json({ results: [
      { title: 'GTA VI: всё о выходе', url: 'https://www.example.com/gta', publishedDate: '2026-12-10T00:00:00.000Z', highlights: ['Игра вышла на PS5 и Xbox Series.'] },
      { title: 'PC version', url: 'https://news.example.org/pc', highlights: ['No PC date.', 'Later.'] }] });
  }

  if (body.model === 'gemini-transcribe-1') {
    await wait(500);
    const said = Buffer.from(body.input[0].data, 'base64').length > 44 + 32000 * 5 ? 'How many people live in Canada?' : 'How many people live';
    return json({ id: 'v1_t', status: 'completed', steps: [{ type: 'model_output', content: [{ type: 'text', text: said }] }] });
  }
  const input = JSON.stringify(body.input);
  const second = /3\.1/.test(body.model);
  const w = wishes(body);
  if (/лимит/.test(input) && !second) return fail(429, 'quota_exceeded', 'daily');
  if (/перегруз/.test(input) && !second || /совсем|никто/.test(input)) return fail(503, 'service_unavailable', 'The model is overloaded.');
  if (/странно/.test(input)) return fail(400, 'strange_thing', 'connect from /192.168.1.5');
  if (/проверка/.test(input)) return fail(403, 'permission_denied', 'Project 1 must be verified before it can use the Gemini API Free tier.');
  if (/минута/.test(input)) return fail(429, 'rate_limit_exceeded', 'per minute');
  if (/забыл|forgot/.test(input) && body.previous_interaction_id) return fail(404, 'not_found', 'Interaction not found');
  if (/молчит/.test(input) && !second) await wait(10000);
  const id = `v1_${++n}`;
  const sees = /"type":"image"/.test(input), remembers = withPhoto.has(body.previous_interaction_id);
  if (sees || remembers) withPhoto.add(id);
  const asked = JSON.stringify(body.input?.filter?.(i => i.type !== 'function_result') ?? '');
  const en = demo && (english.has(body.previous_interaction_id) || /capybara|animals|solve it|weather|percent/i.test(asked) && !/[а-я]/i.test(body.input?.at(-1)?.content?.find?.(c => c.type === 'text')?.text ?? ''));
  if (en) english.add(id);
  const send = sse(res);
  send({ interaction: { id, status: 'in_progress' }, event_type: 'interaction.created' });
  if (/обрыв/.test(input) && !second) { await text(send, TEXT.whole, 0.4); return res.end(); }
  if (/связь/.test(input) && (seen[input] = (seen[input] ?? 0) + 1) % 3) { await text(send, TEXT.whole, 0.4); return res.destroy(); }
  if (/обрыв|связь|перегруз|молчит|лимит/.test(input)) await text(send, TEXT.whole);
  else if (/Дай свой прошлый ответ короче/.test(input)) await text(send, TEXT.shorter);
  else if (/Раскрой свой прошлый ответ/.test(input)) await text(send, TEXT.long);
  else if (/выделенный_текст/.test(input)) await text(send, /перевед/i.test(input) ? TEXT.quoteTranslate : /коротко/i.test(input) ? TEXT.quoteShort : TEXT.quoteExplain);
  else if (/список/.test(input)) await text(send, fit(TEXT.list, w.length));
  else if (sees || remembers) {
    await wait(500);
    if (demo) await text(send, /Реши|Solve it/.test(input) ? en ? TEXT.demoTaskEn : TEXT.demoTask : en ? TEXT.demoPhotoEn : TEXT.demoPhoto);
    else if (/function_result/.test(input)) await text(send, TEXT.mugPrice);
    else if (/сколько стоит/i.test(input)) call(send, 0, 'web_search', { query: 'эмалированная кружка с синей волной цена' });
    else await text(send, /перевед/i.test(input) ? TEXT.mugText : sees ? TEXT.mug : TEXT.mugMore);
  }
  else if (en && /function_result/.test(input)) await text(send, /call_weather/.test(input) ? TEXT.weatherEn : TEXT.capyEn);
  else if (/function_result/.test(input)) await text(send, /call_weather/.test(input) ? TEXT.weather : /call_wikipedia/.test(input) ? 'Высота Эвереста 8848,86 метра [1].' : fit(TEXT.capy, w.length, TEXT.long));
  else if (/вики/i.test(input)) { await wait(300); call(send, 0, 'wikipedia', { query: 'Эверест', lang: 'ru' }); }
  else if (/погод/i.test(input) || en && /weather/i.test(input)) { await wait(300); call(send, 0, 'weather', { place: 'Кишинёв' }); }
  // Уточнение при «всегда»: искать должна сама модель.
  else if (w.search === 'всегда' && w.found === 'не искали' && w.tools.includes('web_search')) { await wait(300); call(send, 0, 'web_search', { query: 'Капибара, полный запрос из разговора' }); }
  else if (/капибар/i.test(input) || en && /capybara/i.test(input)) {
    await wait(300);
    const search = w.tools.includes('web_search') && w.found === 'не искали', photos = w.tools.includes('show_images');
    const find = 'capybara' + (/поздно/.test(input) ? ' late' : /пусто/.test(input) ? ' none' : '');
    if (search) call(send, 0, 'web_search', { query: 'Как выглядит капибара' });
    if (photos) call(send, 1, 'show_images', { query: 'Капибара', query_en: find });
    if (!search && !photos) await text(send, /покажи/i.test(input) ? TEXT.noPhoto : fit(TEXT.capy, w.length, TEXT.long));
  }
  else if (/PlayStation/i.test(input)) {
    const local = input.match(/15 999 MDL/)?.[0], us = input.match(/\$749\.99( \(≈[^)]+\))?/)?.[0] ?? '$749.99';
    await text(send, `PlayStation 5 Pro стоит ${local && /MDL \(/.test(body.system_instruction) ? '15 999 MDL в местном магазине [2]' : us + ' [1]'}.\n\nВ США просят ${us} [1].`);
  }
  else if (/GTA/i.test(input)) await text(send, fit(TEXT.gta, w.length));
  else if (/самк/i.test(input)) await text(send, TEXT.short);
  else await text(send, en ? TEXT.calcEn : TEXT.calc);
  send({ interaction: { id, status: 'completed' }, event_type: 'interaction.completed' });
  send('[DONE]'); res.end();
}).listen(8787, '127.0.0.1', () => console.log('mock on 8787'));
