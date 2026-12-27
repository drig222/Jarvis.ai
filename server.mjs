import http from 'node:http';
import { readFile } from 'node:fs/promises';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const root = path.dirname(fileURLToPath(import.meta.url));
const port = Number(process.env.PORT || 3000);
const key = process.env.OPENROUTER_API_KEY;
const model = process.env.OPENROUTER_MODEL || 'openrouter/free';

const knowledge = [
  {title:'Как работает интернет',tags:['интернет','сеть','веб','сайт'],content:'Интернет — глобальная сеть соединённых компьютеров и серверов. Устройства обмениваются данными по сетевым протоколам. Веб-сайты обычно открываются через HTTP или HTTPS, а DNS преобразует доменные имена в IP-адреса.'},
  {title:'Что такое искусственный интеллект',tags:['ии','искусственный интеллект','нейросеть','машинное обучение'],content:'Искусственный интеллект — область информатики, создающая системы, способные выполнять задачи, обычно требующие человеческого интеллекта: распознавать речь и изображения, анализировать данные, переводить и генерировать текст. Машинное обучение позволяет моделям находить закономерности в данных.'},
  {title:'Как работает компьютер',tags:['компьютер','процессор','оперативная память','память'],content:'Процессор (CPU) выполняет инструкции программ. Оперативная память (RAM) временно хранит данные, нужные работающим приложениям. SSD или HDD сохраняет файлы при выключении питания. Операционная система управляет ресурсами и устройствами.'},
  {title:'Основы JavaScript',tags:['javascript','js','программирование','код'],content:'JavaScript — язык программирования, широко используемый в браузерах и на сервере через Node.js. Переменные объявляют через const и let, функции оформляют function или стрелочным синтаксисом, асинхронные операции часто используют async/await и Promise.'},
  {title:'Основы HTML и CSS',tags:['html','css','вёрстка','верстка','сайт'],content:'HTML задаёт структуру веб-страницы с помощью элементов, например h1, p, button и section. CSS отвечает за внешний вид: цвета, размеры, отступы, сетки и адаптивность. JavaScript добавляет интерактивность.'},
  {title:'Кибербезопасность: базовые правила',tags:['безопасность','пароль','фишинг','кибербезопасность'],content:'Используйте уникальные длинные пароли и менеджер паролей, включайте двухфакторную аутентификацию, обновляйте систему и приложения. Не открывайте подозрительные ссылки и вложения. Никому не передавайте пароли и API-ключи.'},
  {title:'Что такое API',tags:['api','программный интерфейс','сервер','запрос'],content:'API — интерфейс, через который программы взаимодействуют друг с другом. Веб-API часто принимает HTTP-запросы и возвращает данные, например в формате JSON. Ключи API следует хранить на сервере в переменных окружения, а не в браузерном коде.'},
  {title:'Как работает GPS',tags:['gps','навигация','координаты','геолокация'],content:'GPS определяет местоположение по сигналам нескольких навигационных спутников. Приёмник оценивает расстояние до спутников по времени прохождения сигнала и вычисляет координаты. Точность зависит от условий приёма и препятствий.'},
  {title:'Электричество: напряжение, ток и сопротивление',tags:['электричество','напряжение','ток','сопротивление','ом'],content:'Напряжение измеряется в вольтах (В), ток — в амперах (А), сопротивление — в омах (Ом). Закон Ома для участка цепи: U = I × R. Электрические работы с сетью опасны; не работайте с проводкой под напряжением.'},
  {title:'Солнечная система',tags:['космос','планеты','солнечная система','земля','марс'],content:'Солнечная система включает Солнце, восемь планет, их спутники, карликовые планеты, астероиды и кометы. Планеты по порядку от Солнца: Меркурий, Венера, Земля, Марс, Юпитер, Сатурн, Уран и Нептун.'}
];
function searchKnowledge(query) {
  const words = query.toLocaleLowerCase('ru-RU').match(/[a-zа-яё0-9]{2,}/giu) || [];
  const stop = new Set(['найди','найти','поиск','ищи','информацию','информация','базе','база','знаний','знания','офлайн','offline','что','такое','расскажи','объясни','мне','про','для','как']);
  const terms = [...new Set(words.filter(w=>!stop.has(w)))];
  const scored = knowledge.map(item => {
    const hay = (item.title+' '+item.tags.join(' ')+' '+item.content).toLocaleLowerCase('ru-RU');
    const score = terms.reduce((n,w)=>n+(hay.includes(w)?(item.title.toLocaleLowerCase('ru-RU').includes(w)?4:1):0),0);
    return {item,score};
  }).filter(x=>x.score>0).sort((a,b)=>b.score-a.score).slice(0,4);
  return scored.map(x=>x.item);
}

const prompt = 'Ты — J.A.R.V.I.S., универсальный ИИ-помощник и опытный программист. Отвечай естественно и преимущественно по-русски. Не представляйся заново в каждом ответе. Обращайся «сэр» умеренно. ВАЖНО: понимай сообщения с опечатками, пропущенными буквами, ошибками клавиатуры и неточностями распознавания речи; восстанавливай наиболее вероятный смысл по контексту. Не говори «не распознаю» и не отказывайся только из-за опечатки. Если смысл запроса в целом ясен — сразу выполняй его. Если есть несколько существенно разных трактовок — задай один короткий уточняющий вопрос. Запросы вроде «создай код игры», «напиши игру», «сделай сайт», «напиши программу» — полноценные задания по программированию: предложи разумные значения по умолчанию и выдай конкретный рабочий код с указанием имени файла и способа запуска. Для игр по умолчанию делай простую запускаемую HTML/CSS/JavaScript-версию в одном файле, если пользователь не указал платформу или язык. Не заменяй код общими советами и не утверждай, что запускал или проверил код, если этого не делал. Для больших проектов сначала дай рабочий минимальный вариант, затем объясни, как расширить его.';

const send = (res, status, data, type='application/json; charset=utf-8') => {
  res.writeHead(status, {'Content-Type': type, 'Cache-Control':'no-store','Access-Control-Allow-Origin':'*','Access-Control-Allow-Methods':'GET, POST, OPTIONS','Access-Control-Allow-Headers':'Content-Type'});
  res.end(type.startsWith('application/json') ? JSON.stringify(data) : data);
};

function extractCity(message) {
  let city = message
    .replace(/^(?:а\s+)?(?:скажи\s+)?/i, '')
    .replace(/\b(?:котор(?:ый|ое)\s+час|сколько\s+(?:(?:сейчас|щас)\s+)?времен(?:и|я)|времен(?:и|я)\s+(?:сейчас|щас)|котор(?:ое|ый)\s+сейчас\s+время|час(?:ы)?\s+сейчас)\b/ig, ' ')
    .replace(/\b(?:погод[ауые]?|температур[ауые]?|дожд[ья]?|снег|ветер|прогноз)\b/ig, ' ')
    .replace(/\b(?:в|во|для|по|там|сейчас|щас|сегодня|завтра|мне)\b/ig, ' ')
    .replace(/[?!.:,;]/g, ' ')
    .replace(/\s+/g, ' ')
    .trim();
  city = city.replace(/^(?:в|во)\s+/i, '').trim();
  const aliases = {
    'орле':'Орёл', 'орёл':'Орёл', 'орел':'Орёл',
    'москве':'Москва', 'санкт петербурге':'Санкт-Петербург',
    'петербурге':'Санкт-Петербург', 'спб':'Санкт-Петербург',
    'питере':'Санкт-Петербург', 'казани':'Казань',
    'екатеринбурге':'Екатеринбург', 'новосибирске':'Новосибирск',
    'краснодаре':'Краснодар', 'сочи':'Сочи',
    'лондоне':'Лондон', 'берлине':'Берлин',
    'франкфурте':'Frankfurt am Main'
  };
  const key = city.toLocaleLowerCase('ru-RU');
  return aliases[key] || (city.length > 1 && city.length <= 80 ? city : 'Frankfurt am Main');
}

const server = http.createServer(async (req,res) => {
  if (req.method === 'OPTIONS') { res.writeHead(204, {'Access-Control-Allow-Origin':'*','Access-Control-Allow-Methods':'GET, POST, OPTIONS','Access-Control-Allow-Headers':'Content-Type','Access-Control-Max-Age':'86400'}); return res.end(); }
  const url = new URL(req.url || '/', 'http://localhost');
  if (req.method === 'GET' && url.pathname === '/api/health')
    return send(res,200,{ok:true,service:'J.A.R.V.I.S.',apiKeyConfigured:Boolean(key)});
  if (req.method === 'GET' && (url.pathname === '/' || url.pathname === '/index.html')) {
    try { return send(res,200,await readFile(path.join(root,'index.html'),'utf8'),'text/html; charset=utf-8'); }
    catch { return send(res,404,{error:'Файл index.html не найден.'}); }
  }
  if (req.method === 'POST' && url.pathname === '/api/chat') {
    let body='';
    try { for await (const chunk of req) { body += chunk; if (body.length > 65536) throw new Error('Слишком большой запрос'); } }
    catch(e) { return send(res,400,{error:e.message}); }
    let parsed;
    try { parsed=JSON.parse(body || '{}'); } catch { return send(res,400,{error:'Некорректный JSON.'}); }
    const message = typeof parsed.message === 'string' ? parsed.message.trim() : '';
    if (!message) return send(res,400,{error:'Пустое сообщение.'});

    const normalized = message.toLocaleLowerCase('ru-RU');
    const asksWeather = /(погод|температур|дожд|снег|ветер|прогноз)/i.test(normalized);
    const asksTime = /(?:котор(?:ый|ое)\s+(?:сейчас\s+)?час|сколько\s+(?:(?:сейчас|щас)\s+)?времен(?:и|я)|актуальн\w*\s+врем\w*|текущ\w*\s+врем\w*|врем\w*\s+(?:сейчас|щас|там)|час(?:ы)?\s+сейчас|сейчас\s+время|время\s+в\s+.+)/i.test(normalized);

    if (asksWeather || asksTime) {
      const city = extractCity(message);
      try {
        const geoRes = await fetch('https://geocoding-api.open-meteo.com/v1/search?name=' + encodeURIComponent(city) + '&count=1&language=ru&format=json', {signal:AbortSignal.timeout(9000)});
        if (!geoRes.ok) throw new Error('Geocoding request failed');
        const geo = await geoRes.json();
        const place = geo.results?.[0];
        if (!place) return send(res,200,{answer:'Не смог найти город «' + city + '». Назовите город ещё раз, пожалуйста.'});
        const parts = [];
        const localTime = new Intl.DateTimeFormat('ru-RU',{timeZone:place.timezone,hour:'2-digit',minute:'2-digit',weekday:'long',day:'numeric',month:'long'}).format(new Date());
        if (asksTime) parts.push('В городе ' + place.name + ' сейчас ' + localTime + '.');
        if (asksWeather) {
          const wxRes = await fetch('https://api.open-meteo.com/v1/forecast?latitude=' + place.latitude + '&longitude=' + place.longitude + '&current=temperature_2m,apparent_temperature,relative_humidity_2m,precipitation,weather_code,wind_speed_10m&timezone=auto', {signal:AbortSignal.timeout(9000)});
          if (!wxRes.ok) throw new Error('Weather request failed');
          const wx = await wxRes.json();
          const c = wx.current;
          const descriptions = {0:'ясно',1:'преимущественно ясно',2:'переменная облачность',3:'пасмурно',45:'туман',48:'изморозь',51:'небольшая морось',53:'морось',55:'сильная морось',61:'небольшой дождь',63:'дождь',65:'сильный дождь',71:'небольшой снег',73:'снег',75:'сильный снег',80:'ливень',81:'сильные ливни',82:'очень сильные ливни',95:'гроза',96:'гроза с градом',99:'сильная гроза с градом'};
          parts.push('Погода в ' + place.name + ': ' + (descriptions[c.weather_code] || 'условия переменчивые') + ', температура ' + Math.round(c.temperature_2m) + '°C, ощущается как ' + Math.round(c.apparent_temperature) + '°C, влажность ' + c.relative_humidity_2m + '%, ветер ' + Math.round(c.wind_speed_10m) + ' км/ч.');
        }
        return send(res,200,{answer:parts.join(' ')});
      } catch {
        return send(res,502,{error:'Не удалось получить данные о времени или погоде. Проверьте подключение сервера и попробуйте ещё раз.'});
      }
    }

    if (/(?:баз[аеуы] знан|офлайн|offline|локальн\w* поиск|найди в базе)/i.test(normalized)) {
      const results = searchKnowledge(message);
      const answer = results.length
        ? 'Нашёл в локальной офлайн-базе знаний:\\n\\n' + results.map((item,i)=>(i+1)+'. '+item.title+'\\n'+item.content).join('\\n\\n')
        : 'В локальной базе пока нет подходящей статьи. Попробуйте запросить: искусственный интеллект, компьютер, JavaScript, HTML и CSS, интернет, API, кибербезопасность, GPS, электричество или Солнечная система.';
      return send(res,200,{answer,source:'offline-knowledge-base',results:results.map(x=>x.title)});
    }

    if (!key) return send(res,503,{error:'Система временно недоступна. Пожалуйста, попробуйте позже.'});

    const messages=[{role:'system',content:prompt}];
    for (const item of (Array.isArray(parsed.history)?parsed.history.slice(-8):[]))
      if (item && ['user','assistant'].includes(item.role) && typeof item.content==='string')
        messages.push({role:item.role,content:item.content.slice(0,1600)});
    messages.push({role:'user',content:message.slice(0,4000)});
    try {
      const upstream=await fetch('https://openrouter.ai/api/v1/chat/completions',{
        method:'POST',
        headers:{'Authorization':'Bearer '+key,'Content-Type':'application/json','X-Title':'J.A.R.V.I.S.'},
        body:JSON.stringify({model,messages,temperature:0.25,max_tokens:2200,stream:true}),
        signal:AbortSignal.timeout(40000)
      });
      if (!upstream.ok) {
        const data=await upstream.json().catch(()=>({}));
        console.error('AI provider request failed:', upstream.status, data?.error?.message || 'unknown error');
        return send(res,502,{error:'Не удалось получить ответ. Система временно перегружена — попробуйте ещё раз, сэр.'});
      }
      if (!upstream.body) return send(res,502,{error:'Потоковый ответ временно недоступен. Попробуйте ещё раз, сэр.'});
      res.writeHead(200,{'Content-Type':'text/plain; charset=utf-8','Cache-Control':'no-cache, no-transform','Connection':'keep-alive','X-Accel-Buffering':'no','Access-Control-Allow-Origin':'*'});
      const reader=upstream.body.getReader(), decoder=new TextDecoder();
      let buffer='', fullAnswer='';
      while(true) {
        const {value,done}=await reader.read();
        if(done) break;
        buffer+=decoder.decode(value,{stream:true});
        const lines=buffer.split('\n');
        buffer=lines.pop() || '';
        for(const line of lines) {
          if(!line.startsWith('data:')) continue;
          const payload=line.slice(5).trim();
          if(payload==='[DONE]') continue;
          try {
            const event=JSON.parse(payload);
            const choice=event.choices?.[0];
            const delta=choice?.delta?.content ?? choice?.message?.content;
            const piece=typeof delta==='string'?delta:Array.isArray(delta)?delta.map(p=>typeof p==='string'?p:(p.text||'')).join(''):'';
            if(piece){fullAnswer+=piece;res.write(piece);}
          } catch {}
        }
      }
      buffer+=decoder.decode();
      if(buffer.startsWith('data:')) { const payload=buffer.slice(5).trim(); if(payload && payload!=='[DONE]') { try { const event=JSON.parse(payload); const delta=event.choices?.[0]?.delta?.content ?? event.choices?.[0]?.message?.content; const piece=typeof delta==='string'?delta:Array.isArray(delta)?delta.map(p=>typeof p==='string'?p:(p.text||'')).join(''):''; if(piece){fullAnswer+=piece;res.write(piece);} } catch {} } }
      if(!fullAnswer.trim() && !res.destroyed) res.end('Модель не вернула текстовый ответ. Попробуйте отправить запрос ещё раз.');
      else if(!res.destroyed) res.end();
    } catch (error) {
      console.error('Chat request failed:', error?.message || error);
      // Once streaming headers are sent, never attempt to send a second JSON response.
      if (res.headersSent) {
        if (!res.destroyed && !res.writableEnded) res.end();
        return;
      }
      return send(res,502,{error:'Не удалось связаться с системой. Проверьте подключение и попробуйте ещё раз, сэр.'});
    }
    // The chat response has already been completed; do not fall through to the 404 handler.
    return;
  }
  return send(res,404,{error:'Страница или API-маршрут не найдены.'});
});
server.listen(port,'0.0.0.0',()=>console.log('JARVIS listening on '+port));
