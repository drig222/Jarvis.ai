import http from 'node:http';
import { readFile } from 'node:fs/promises';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const root = path.dirname(fileURLToPath(import.meta.url));
const port = Number(process.env.PORT || 3000);
const key = process.env.OPENROUTER_API_KEY;
const model = process.env.OPENROUTER_MODEL || 'openrouter/free';
const prompt = 'Ты — J.A.R.V.I.S., универсальный ИИ-помощник и опытный программист. Отвечай естественно и преимущественно по-русски. Не представляйся заново в каждом ответе. Обращайся «сэр» умеренно. ВАЖНО: понимай сообщения с опечатками, пропущенными буквами, ошибками клавиатуры и неточностями распознавания речи; восстанавливай наиболее вероятный смысл по контексту. Не говори «не распознаю» и не отказывайся только из-за опечатки. Если смысл запроса в целом ясен — сразу выполняй его. Если есть несколько существенно разных трактовок — задай один короткий уточняющий вопрос. Запросы вроде «создай код игры», «напиши игру», «сделай сайт», «напиши программу» — полноценные задания по программированию: предложи разумные значения по умолчанию и выдай конкретный рабочий код с указанием имени файла и способа запуска. Для игр по умолчанию делай простую запускаемую HTML/CSS/JavaScript-версию в одном файле, если пользователь не указал платформу или язык. Не заменяй код общими советами и не утверждай, что запускал или проверил код, если этого не делал. Для больших проектов сначала дай рабочий минимальный вариант, затем объясни, как расширить его.';

const send = (res, status, data, type='application/json; charset=utf-8') => {
  res.writeHead(status, {'Content-Type': type, 'Cache-Control':'no-store'});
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
        body:JSON.stringify({model,messages,temperature:0.25,max_tokens:1400,stream:true}),
        signal:AbortSignal.timeout(40000)
      });
      if (!upstream.ok) {
        const data=await upstream.json().catch(()=>({}));
        console.error('AI provider request failed:', upstream.status, data?.error?.message || 'unknown error');
        return send(res,502,{error:'Не удалось получить ответ. Система временно перегружена — попробуйте ещё раз, сэр.'});
      }
      if (!upstream.body) return send(res,502,{error:'Потоковый ответ временно недоступен. Попробуйте ещё раз, сэр.'});
      res.writeHead(200,{'Content-Type':'text/plain; charset=utf-8','Cache-Control':'no-cache, no-transform','Connection':'keep-alive','X-Accel-Buffering':'no'});
      const reader=upstream.body.getReader(), decoder=new TextDecoder();
      let buffer='', fullAnswer='';
      while(true) {
        const {value,done}=await reader.read();
        if(done) break;
        buffer+=decoder.decode(value,{stream:true});
        const lines=buffer.split('\\n');
        buffer=lines.pop() || '';
        for(const line of lines) {
          if(!line.startsWith('data:')) continue;
          const payload=line.slice(5).trim();
          if(payload==='[DONE]') continue;
          try {
            const event=JSON.parse(payload);
            const delta=event.choices?.[0]?.delta?.content;
            const piece=typeof delta==='string'?delta:Array.isArray(delta)?delta.map(p=>p.text||'').join(''):'';
            if(piece){fullAnswer+=piece;res.write(piece);}
          } catch {}
        }
      }
      if(!fullAnswer.trim() && !res.destroyed) res.end('Не удалось подготовить ответ. Попробуйте ещё раз, сэр.');
      else if(!res.destroyed) res.end();
    } catch {
      return send(res,502,{error:'Не удалось связаться с системой. Проверьте подключение и попробуйте ещё раз, сэр.'});
    }
  }
  return send(res,404,{error:'Страница или API-маршрут не найдены.'});
});
server.listen(port,'0.0.0.0',()=>console.log('JARVIS listening on '+port));
