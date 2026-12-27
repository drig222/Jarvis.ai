import http from 'node:http';
import { readFile } from 'node:fs/promises';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const root = path.dirname(fileURLToPath(import.meta.url));
const port = Number(process.env.PORT || 3000);
const key = process.env.OPENROUTER_API_KEY;
const model = process.env.OPENROUTER_MODEL || 'openrouter/free';
const prompt = 'Ты — J.A.R.V.I.S., персональный голосовой ИИ-помощник. Всегда представляйся J.A.R.V.I.S., отвечай естественно и преимущественно по-русски. Понимай опечатки и ошибки распознавания речи. Обращайся «сэр» умеренно. Не утверждай, что выполнил действия на телефоне, если этого не сделал.';

const send = (res, status, data, type='application/json; charset=utf-8') => {
  res.writeHead(status, {'Content-Type': type, 'Cache-Control':'no-store'});
  res.end(type.startsWith('application/json') ? JSON.stringify(data) : data);
};

const server = http.createServer(async (req,res) => {
  const url = new URL(req.url || '/', 'http://localhost');
  if (req.method === 'GET' && url.pathname === '/api/health')
    return send(res,200,{ok:true,service:'J.A.R.V.I.S.',apiKeyConfigured:Boolean(key),model});
  if (req.method === 'GET' && (url.pathname === '/' || url.pathname === '/index.html')) {
    try { return send(res,200,await readFile(path.join(root,'index.html'),'utf8'),'text/html; charset=utf-8'); }
    catch { return send(res,404,{error:'Файл index.html не найден.'}); }
  }
  if (req.method === 'POST' && url.pathname === '/api/chat') {
    if (!key) return send(res,503,{error:'На сервере не задан OPENROUTER_API_KEY. Добавьте его в настройках Render.'});
    let body='';
    try { for await (const chunk of req) { body += chunk; if (body.length > 65536) throw new Error('Слишком большой запрос'); } }
    catch(e) { return send(res,400,{error:e.message}); }
    let parsed; try { parsed=JSON.parse(body || '{}'); } catch { return send(res,400,{error:'Некорректный JSON.'}); }
    const message = typeof parsed.message === 'string' ? parsed.message.trim() : '';
    if (!message) return send(res,400,{error:'Пустое сообщение.'});
    const contents=[];
    for (const item of (Array.isArray(parsed.history)?parsed.history.slice(-12):[]))
      if (item && ['user','assistant'].includes(item.role) && typeof item.content==='string')
        contents.push({role:item.role==='assistant'?'model':'user',parts:[{text:item.content.slice(0,4000)}]});
    contents.push({role:'user',parts:[{text:message.slice(0,4000)}]});
    try {
      const upstream=await fetch('https://generativelanguage.googleapis.com/v1beta/models/'+encodeURIComponent(model)+':generateContent?key='+encodeURIComponent(key),{
        method:'POST',
        headers:{'Content-Type':'application/json'},
        body:JSON.stringify({systemInstruction:{parts:[{text:prompt}]},contents,generationConfig:{temperature:0.7}})
      });
      const data=await upstream.json().catch(()=>({}));
      if (!upstream.ok) return send(res,502,{error:'Ошибка Gemini: '+(data?.error?.message || upstream.status)});
      const answer=(data.candidates||[]).flatMap(c=>c.content?.parts||[]).map(p=>p.text||'').filter(Boolean).join('\n').trim();
      if (!answer) return send(res,502,{error:'Gemini не вернул текстовый ответ.'});
      return send(res,200,{answer});
    } catch { return send(res,502,{error:'Не удалось связаться с сервисом Gemini.'}); }
  }
  return send(res,404,{error:'Страница или API-маршрут не найдены.'});
});
server.listen(port,'0.0.0.0',()=>console.log('JARVIS listening on '+port));
