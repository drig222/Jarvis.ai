import http from 'node:http';
import { readFile } from 'node:fs/promises';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { parsePhoneNumberFromString } from 'libphonenumber-js';

const root = path.dirname(fileURLToPath(import.meta.url));
const port = Number(process.env.PORT || 3000);
const key = process.env.OPENROUTER_API_KEY;
const model = process.env.OPENROUTER_MODEL || 'openrouter/free';
let freeModelRateLimitedUntil = 0;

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
  {title:'Солнечная система',tags:['космос','планеты','солнечная система','земля','марс'],content:'Солнечная система включает Солнце, восемь планет, их спутники, карликовые планеты, астероиды и кометы. Планеты по порядку от Солнца: Меркурий, Венера, Земля, Марс, Юпитер, Сатурн, Уран и Нептун.'},

  {title:'Алгебра 7 класс: рациональные числа и действия',tags:['алгебра','рациональные числа','дроби','отрицательные числа','модуль','7 класс'],content:'Рациональные числа — целые числа и дроби. На числовой прямой числа правее больше. При сложении чисел с одинаковыми знаками складываем модули и сохраняем знак; с разными знаками вычитаем меньший модуль из большего и ставим знак числа с большим модулем. Минус на минус при умножении или делении даёт плюс, разные знаки — минус. Делить на ноль нельзя. Модуль числа — расстояние от нуля: |−5|=5.'},
  {title:'Алгебра 7 класс: выражения, скобки и подобные слагаемые',tags:['алгебра','выражения','скобки','подобные слагаемые','коэффициент','7 класс'],content:'Коэффициент — числовой множитель при букве: в −4x коэффициент −4. Подобные слагаемые имеют одинаковую буквенную часть: 3x+5x=8x. Раскрытие скобок: a(b+c)=ab+ac; перед скобками минус меняет знаки всех слагаемых: −(a−b)=−a+b. Пример: 2(x+3)−x=2x+6−x=x+6.'},
  {title:'Алгебра 7 класс: линейные уравнения',tags:['алгебра','уравнения','линейное уравнение','корень уравнения','7 класс'],content:'Уравнение — равенство с неизвестным. Корень — значение, при котором равенство верно. Раскрой скобки, перенеси слагаемые с x в одну сторону, числа — в другую, приведи подобные и раздели на коэффициент. Пример: 3x−5=10 → 3x=15 → x=5. Проверка: 3·5−5=10.'},
  {title:'Алгебра 7 класс: пропорции и проценты',tags:['алгебра','пропорция','проценты','отношение','7 класс'],content:'Пропорция a/b=c/d верна, если ad=bc. Процент — одна сотая: p%=p/100. Чтобы найти p% от числа N, вычисли N·p/100. Чтобы узнать, сколько процентов A составляет от B, вычисли A/B·100%. Пример: 15% от 200 = 200·0,15=30.'},
  {title:'Алгебра 7 класс: степени и свойства',tags:['алгебра','степень','основание','показатель','степени','7 класс'],content:'Степень aⁿ — произведение n одинаковых множителей a. a⁰=1 при a≠0. При умножении степеней с одинаковым основанием показатели складываются: aᵐ·aⁿ=aᵐ⁺ⁿ. При делении вычитаются: aᵐ/aⁿ=aᵐ⁻ⁿ (a≠0). Степень степени: (aᵐ)ⁿ=aᵐⁿ.'},
  {title:'Алгебра 7 класс: координатная плоскость и графики',tags:['алгебра','координаты','координатная плоскость','график','функция','7 класс'],content:'Координатная плоскость образована перпендикулярными осями Ox и Oy. Точка записывается (x;y): сначала абсцисса x, затем ордината y. Функция задаёт каждому допустимому x единственное y. График y=kx — прямая через начало координат. Для построения таблицы выбери несколько x, вычисли y и отметь точки.'},
  {title:'Геометрия 7 класс: точки, прямые, отрезки и углы',tags:['геометрия','точка','прямая','луч','отрезок','угол','7 класс'],content:'Через две различные точки проходит единственная прямая. Отрезок имеет начало и конец, луч — начало и бесконечное продолжение в одну сторону. Острый угол меньше 90°, прямой равен 90°, тупой между 90° и 180°, развёрнутый равен 180°. Смежные углы в сумме дают 180°, вертикальные углы равны.'},
  {title:'Геометрия 7 класс: параллельные прямые и секущая',tags:['геометрия','параллельные прямые','секущая','накрест лежащие','соответственные углы','7 класс'],content:'Если две параллельные прямые пересечены секущей, соответственные углы равны, накрест лежащие углы равны, а односторонние в сумме дают 180°. Эти признаки также помогают доказать параллельность прямых.'},
  {title:'Геометрия 7 класс: треугольники и их свойства',tags:['геометрия','треугольник','равнобедренный','равносторонний','сумма углов','7 класс'],content:'Сумма внутренних углов любого треугольника равна 180°. В равнобедренном треугольнике углы при основании равны; медиана к основанию одновременно является высотой и биссектрисой. Равносторонний треугольник имеет три угла по 60°. Каждая сторона треугольника меньше суммы двух других.'},
  {title:'Геометрия 7 класс: признаки равенства треугольников',tags:['геометрия','равенство треугольников','сторона угол сторона','7 класс'],content:'Основные признаки равенства треугольников: 1) по двум сторонам и углу между ними; 2) по стороне и двум прилежащим к ней углам; 3) по трём сторонам. При доказательстве подпиши соответствующие элементы и укажи подходящий признак.'},
  {title:'Геометрия 7 класс: периметр и площади фигур',tags:['геометрия','периметр','площадь','прямоугольник','квадрат','параллелограмм','7 класс'],content:'Периметр — сумма длин сторон. Прямоугольник: P=2(a+b), S=ab. Квадрат: P=4a, S=a². Параллелограмм: S=a·h. Треугольник: S=(a·h)/2. Высота перпендикулярна основанию. Площадь измеряется в квадратных единицах.'},
  {title:'Геометрия 7 класс: окружность и круг',tags:['геометрия','окружность','круг','радиус','диаметр','пи','7 класс'],content:'Радиус r соединяет центр с окружностью, диаметр d=2r. Длина окружности C=2πr=πd, площадь круга S=πr². π приблизительно равно 3,14.'},
  {title:'Вероятность 7 класс: случайные события',tags:['вероятность','случайное событие','достоверное','невозможное','равновозможные','7 класс'],content:'Достоверное событие происходит всегда, невозможное — никогда, случайное может произойти или нет. Если все исходы равновозможны, вероятность P(A)=m/n, где n — число всех исходов, m — число благоприятных. 0≤P(A)≤1. При броске честного кубика вероятность чётного числа равна 3/6=1/2.'},
  {title:'Вероятность 7 класс: противоположные события',tags:['вероятность','противоположное событие','дополнение','7 класс'],content:'Противоположное событие Ā означает, что A не произошло. Вероятности противоположных событий складываются в 1: P(Ā)=1−P(A). Вероятность не выбросить шестёрку на честном кубике равна 1−1/6=5/6.'},
  {title:'Статистика 7 класс: среднее, медиана, мода и размах',tags:['статистика','среднее арифметическое','медиана','мода','размах','7 класс'],content:'Среднее арифметическое — сумма значений, делённая на их количество. Медиана — центральное значение упорядоченного ряда; при чётном количестве это среднее двух центральных. Мода — самое частое значение. Размах — максимум минус минимум. Для ряда 2, 3, 3, 7: среднее 3,75; медиана 3; мода 3; размах 5.'},
  {title:'Статистика 7 класс: таблицы, диаграммы и частоты',tags:['статистика','таблица','диаграмма','частота','гистограмма','7 класс'],content:'Частота показывает, сколько раз встретилось значение; относительная частота — его доля от общего числа наблюдений. Данные представляют таблицей, столбчатой или круговой диаграммой. Для круговой диаграммы угол сектора = доля·360°. Сумма частот равна числу наблюдений, сумма долей равна 1 (100%).'}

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

function cleanAnswer(value) {
  return String(value || '')
    .replace(/\x60{3}[\w-]*\s*([\s\S]*?)\x60{3}/g, '$1')
    .replace(/\x60([^\x60]+)\x60/g, '$1')
    .replace(/!\[([^\]]*)\]\((https?:\/\/[^)]+)\)/g, '$1 — $2')
    .replace(/\[([^\]]+)\]\((https?:\/\/[^)\s]+)(?:\s+"[^"]*")?\)/g, '$1 — $2')
    .replace(/^\s{0,3}#{1,6}\s*/gm, '')
    .replace(/^\s{0,3}>\s?/gm, '')
    .replace(/^\s*[-+*]\s+/gm, '')
    .replace(/^\s*\d+[.)]\s+/gm, '')
    .replace(/(\*\*|__)(.*?)\1/g, '$2')
    .replace(/(\*|_)(.*?)\1/g, '$2')
    .replace(/~~(.*?)~~/g, '$1')
    .replace(/^\s*[-*_]{3,}\s*$/gm, '')
    .replace(/[ \t]+\n/g, '\n')
    .replace(/\n{3,}/g, '\n\n')
    .trim();
}

function offlineFallback(message) {
  const results = searchKnowledge(message);
  if (results.length) {
    return 'Дневной лимит бесплатной онлайн-модели исчерпан. Пока отвечаю из локальной базы J.A.R.V.I.S. — это не ответ нейросети:\n\n' +
      results.map((item,i)=>(i+1)+'. '+item.title+'\n'+item.content).join('\n\n') +
      '\n\nДля полного онлайн-ответа попробуйте позже или подключите платную модель в OpenRouter.';
  }
  return 'Дневной лимит бесплатной онлайн-модели исчерпан. Для этого вопроса локальной базы недостаточно. Переключитесь в режим «Офлайн» для доступных локальных ответов или попробуйте онлайн позже. Для полного онлайн-доступа можно пополнить баланс OpenRouter.';
}

const prompt = 'Ты — J.A.R.V.I.S., универсальный ИИ-помощник и опытный программист. Отвечай естественно и преимущественно по-русски. Не представляйся заново в каждом ответе. Обращайся «сэр» умеренно. ВАЖНО: понимай сообщения с опечатками, пропущенными буквами, ошибками клавиатуры и неточностями распознавания речи; восстанавливай наиболее вероятный смысл по контексту. Не говори «не распознаю» и не отказывайся только из-за опечатки. Если смысл запроса в целом ясен — сразу выполняй его. Если есть несколько существенно разных трактовок — задай один короткий уточняющий вопрос. Запросы вроде «создай код игры», «напиши игру», «сделай сайт», «напиши программу» — полноценные задания по программированию: предложи разумные значения по умолчанию и выдай конкретный рабочий код с указанием имени файла и способа запуска. Для игр по умолчанию делай простую запускаемую HTML/CSS/JavaScript-версию в одном файле, если пользователь не указал платформу или язык. Не заменяй код общими советами и не утверждай, что запускал или проверил код, если этого не делал. Для больших проектов сначала дай рабочий минимальный вариант, затем объясни, как расширить его. Для запросов на создание 3D, анимации и игр: создавай самостоятельные интерактивные браузерные проекты. По умолчанию верни один полный HTML-файл в блоке ```html ... ```, с CSS и JavaScript внутри; для 3D используй WebGL или CSS 3D, для анимации — requestAnimationFrame, для игр — управление клавиатурой/касанием, игровой цикл, счёт и перезапуск. Сделай понятный интерфейс и адаптацию под телефон. Не ограничивайся описанием или псевдокодом. Если проект слишком большой, сначала дай компактную запускаемую версию. Не утверждай, что модель или файл уже экспортированы, если это не так. Для простых практических вопросов (например, как установить приложение или игру) отвечай сразу, коротко и пошагово. Если пользователь прислал фото задания, прочитай условие с изображения, реши его и объясни ход решения понятным языком. Для школьных задач сначала покажи правило или формулу, затем решение и проверку.';

function decodeHtml(value=''){return value.replace(/&amp;/g,'&').replace(/&quot;/g,'"').replace(/&#x27;|&#39;/g,"'").replace(/&lt;/g,'<').replace(/&gt;/g,'>').replace(/&nbsp;/g,' ');}
function stripHtml(value=''){return decodeHtml(value.replace(/<script[\s\S]*?<\/script>/gi,' ').replace(/<style[\s\S]*?<\/style>/gi,' ').replace(/<[^>]+>/g,' ').replace(/\s+/g,' ')).trim();}


function isSafePublicUrl(value){
  try{
    const u=new URL(value);
    if(!['http:','https:'].includes(u.protocol)||u.username||u.password)return false;
    const h=u.hostname.toLowerCase().replace(/^\[|\]$/g,'');
    if(h==='localhost'||h.endsWith('.localhost')||h.endsWith('.local')||h==='::1'||h.startsWith('fc')||h.startsWith('fd')||h.startsWith('fe80:'))return false;
    if(/^\d{1,3}(?:\.\d{1,3}){3}$/.test(h)){
      const p=h.split('.').map(Number);
      if(p.some(n=>n>255)||p[0]===10||p[0]===127||p[0]===0||p[0]===169&&p[1]===254||p[0]===172&&p[1]>=16&&p[1]<=31||p[0]===192&&p[1]===168||p[0]>=224)return false;
    }
    return true;
  }catch{return false;}
}
async function fetchPublicPage(value){
  let current=value;
  const headers={'User-Agent':'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/131 Safari/537.36','Accept-Language':'ru-RU,ru;q=0.9,en;q=0.8','Accept':'text/html,application/xhtml+xml,application/json;q=0.9,*/*;q=0.8'};
  for(let i=0;i<5;i++){
    if(!isSafePublicUrl(current))throw new Error('Ссылка ведёт на неподдерживаемый или локальный адрес.');
    const response=await fetch(current,{headers,redirect:'manual',signal:AbortSignal.timeout(15000)});
    if([301,302,303,307,308].includes(response.status)){
      const location=response.headers.get('location');
      if(!location)throw new Error('Сайт вернул неполную переадресацию.');
      current=new URL(location,current).href;
      continue;
    }
    if(!response.ok)throw new Error('Страница вернула HTTP '+response.status);
    const type=response.headers.get('content-type')||'';
    if(!/text\/html|application\/xhtml\+xml|application\/json|text\/plain/i.test(type))return {url:current,title:'Материал по ссылке',description:'Сайт отдал файл типа '+type+', но его содержимое нельзя прочитать как веб-страницу.'};
    const raw=(await response.text()).slice(0,1200000);
    if(/application\/json/i.test(type)){
      let data;try{data=JSON.parse(raw);}catch{}
      return {url:current,title:data?.title||'Материал по ссылке',description:data?.description||'',text:JSON.stringify(data||raw).slice(0,18000)};
    }
    const title=stripHtml(raw.match(/<title[^>]*>([\s\S]*?)<\/title>/i)?.[1]||'');
    const description=decodeHtml(raw.match(/<meta[^>]+(?:name|property)=["'](?:description|og:description|twitter:description)["'][^>]+content=["']([^"']*)/i)?.[1]||raw.match(/<meta[^>]+content=["']([^"']*)["'][^>]+(?:name|property)=["'](?:description|og:description|twitter:description)/i)?.[1]||'');
    const clean=raw.replace(/<(script|style|noscript|svg|nav|footer|header|form)[\s\S]*?<\/\1>/gi,' ').replace(/<(br|\/p|\/div|\/article|\/section|\/li|\/h[1-6])\b[^>]*>/gi,'\n').replace(/<[^>]+>/g,' ');
    const text=stripHtml(clean).slice(0,18000);
    return {url:current,title:title||description||'Страница по ссылке',description,text};
  }
  throw new Error('Слишком много переадресаций.');
}
async function fetchTikTokMetadata(value){
  try{
    const endpoint='https://www.tiktok.com/oembed?url='+encodeURIComponent(value);
    const r=await fetch(endpoint,{headers:{'User-Agent':'Mozilla/5.0'},signal:AbortSignal.timeout(12000)});
    if(!r.ok)throw new Error('TikTok oEmbed HTTP '+r.status);
    const d=await r.json();
    return {title:d.title||'Видео TikTok',author:d.author_name||'',html:d.html||''};
  }catch(e){return {title:'Видео TikTok',reason:e.message};}
}

function extractYouTubeVideoId(value=''){
  try{
    const u=new URL(value);
    if(!/(^|\.)youtube\.com$/i.test(u.hostname)&&u.hostname!=='youtu.be'&&!/(^|\.)youtube-nocookie\.com$/i.test(u.hostname))return '';
    if(u.hostname==='youtu.be')return u.pathname.split('/').filter(Boolean)[0]||'';
    if(u.pathname==='/watch')return u.searchParams.get('v')||'';
    const m=u.pathname.match(/^\/(?:shorts|embed|live)\/([\w-]{6,})/);
    return m?.[1]||'';
  }catch{return '';}
}
async function fetchYouTubeTranscript(videoId){
  const headers={'User-Agent':'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/131 Safari/537.36','Accept-Language':'ru-RU,ru;q=0.9,en;q=0.8'};
  const page=await fetch('https://www.youtube.com/watch?v='+encodeURIComponent(videoId),{headers,signal:AbortSignal.timeout(18000)});
  if(!page.ok)throw new Error('YouTube page HTTP '+page.status);
  const html=await page.text();
  const titleMatch=html.match(/<title>([\s\S]*?)<\/title>/i);
  const title=titleMatch?stripHtml(titleMatch[1]).replace(/\s*-\s*YouTube$/,''):'Видео YouTube';
  const playerMatch=html.match(/ytInitialPlayerResponse\s*=\s*(\{[\s\S]*?\})\s*;/);
  if(!playerMatch)return {title,transcript:'',reason:'Не удалось получить данные видеоплеера (возможно, видео ограничено или требует входа).'};
  let player;
  try{player=JSON.parse(playerMatch[1]);}catch{return {title,transcript:'',reason:'YouTube не предоставил данные видеоплеера.'};}
  const tracks=player?.captions?.playerCaptionsTracklistRenderer?.captionTracks||[];
  if(!tracks.length)return {title,transcript:'',reason:'У видео нет доступных субтитров.'};
  const track=tracks.find(x=>/^ru(?:-|$)/i.test(x.languageCode||''))||tracks.find(x=>/^en(?:-|$)/i.test(x.languageCode||''))||tracks[0];
  const captionUrl=new URL(track.baseUrl);
  captionUrl.searchParams.set('fmt','json3');
  const captionRes=await fetch(captionUrl,{headers,signal:AbortSignal.timeout(18000)});
  if(!captionRes.ok)throw new Error('YouTube captions HTTP '+captionRes.status);
  const captionData=await captionRes.json();
  const transcript=(captionData.events||[]).flatMap(e=>(e.segs||[]).map(s=>s.utf8||'')).join(' ').replace(/\s+/g,' ').trim();
  return {title,transcript:transcript.slice(0,24000),language:track.languageCode||'unknown',reason:transcript?'':'Субтитры оказались пустыми.'};
}

function russianNumber(n, feminine = false) {
  const units = feminine
    ? ['ноль','одна','две','три','четыре','пять','шесть','семь','восемь','девять']
    : ['ноль','один','два','три','четыре','пять','шесть','семь','восемь','девять'];
  const teens = ['десять','одиннадцать','двенадцать','тринадцать','четырнадцать','пятнадцать','шестнадцать','семнадцать','восемнадцать','девятнадцать'];
  const tens = ['','','двадцать','тридцать','сорок','пятьдесят'];
  if (n < 10) return units[n];
  if (n < 20) return teens[n - 10];
  return tens[Math.floor(n / 10)] + (n % 10 ? ' ' + units[n % 10] : '');
}
function formatRussianTime(timeZone) {
  const parts = new Intl.DateTimeFormat('ru-RU', {
    timeZone, hour: '2-digit', minute: '2-digit', hourCycle: 'h23'
  }).formatToParts(new Date());
  const hour24 = Number(parts.find(x => x.type === 'hour').value);
  const minute = Number(parts.find(x => x.type === 'minute').value);
  const hour12 = hour24 % 12 || 12;
  const period = hour24 < 4 ? 'ночи'
    : hour24 < 12 ? 'утра'
    : hour24 < 17 ? 'дня' : 'вечера';
  const hourWord = hour12 === 1 ? 'час' : hour12 < 5 ? 'часа' : 'часов';
  let result = russianNumber(hour12) + ' ' + hourWord + ' ' + period;
  if (minute > 0) {
    const minuteWord = minute % 10 === 1 && minute !== 11 ? 'минута'
      : minute % 10 >= 2 && minute % 10 <= 4 && (minute < 12 || minute > 14) ? 'минуты' : 'минут';
    result += ' и ' + russianNumber(minute, true) + ' ' + minuteWord;
  }
  return result + '.';
}

async function searchWeb(query){
 const q=String(query||'').slice(0,300);
 const headers={'User-Agent':'Mozilla/5.0 (compatible; JARVIS/1.0)'};
 const providers=await Promise.allSettled([
  (async()=>{const r=await fetch('https://html.duckduckgo.com/html/?q='+encodeURIComponent(q),{headers,signal:AbortSignal.timeout(12000)});if(!r.ok)throw new Error('DuckDuckGo '+r.status);const html=await r.text(),out=[];const re=/<a[^>]*class="result__a"[^>]*href="([^"]+)"[^>]*>([\s\S]*?)<\/a>[\s\S]*?<(?:a|div)[^>]*class="result__snippet"[^>]*>([\s\S]*?)<\/(?:a|div)>/gi;for(const m of html.matchAll(re)){let url=decodeHtml(m[1]);try{const u=new URL(url,'https://duckduckgo.com');url=u.searchParams.get('uddg')?decodeURIComponent(u.searchParams.get('uddg')):url;}catch{}if(/^https?:\/\//i.test(url)){const title=stripHtml(m[2]),snippet=stripHtml(m[3]);if(title&&snippet)out.push({title,url,snippet,site:'DuckDuckGo'});}if(out.length>=5)break;}return out;})(),
  (async()=>{const r=await fetch('https://www.bing.com/search?format=rss&q='+encodeURIComponent(q),{headers,signal:AbortSignal.timeout(12000)});if(!r.ok)throw new Error('Bing '+r.status);const xml=await r.text(),out=[];for(const m of xml.matchAll(/<item>([\s\S]*?)<\/item>/gi)){const block=m[1],get=t=>{const x=block.match(new RegExp('<'+t+'>([\\s\\S]*?)<\\/'+t+'>','i'));return x?decodeHtml(x[1].replace(/<!\[CDATA\[|\]\]>/g,'')):''};const title=get('title'),url=get('link'),snippet=get('description');if(title&&url&&/^https?:\/\//i.test(url))out.push({title,url,snippet,site:'Bing'});if(out.length>=5)break;}return out;})(),
  (async()=>{const r=await fetch('https://www.google.com/search?q='+encodeURIComponent(q)+'&num=10&hl=ru',{headers:{...headers,'Accept-Language':'ru-RU,ru;q=0.9,en;q=0.8'},signal:AbortSignal.timeout(12000)});if(!r.ok)throw new Error('Google '+r.status);const html=await r.text(),out=[],seen=new Set();const re=/<a\b[^>]*href="([^"]+)"[^>]*>([\s\S]*?)<\/a>/gi;for(const m of html.matchAll(re)){let url=m[1];if(url.startsWith('/url?')){try{const u=new URL(url,'https://www.google.com');url=u.searchParams.get('q')||u.searchParams.get('url')||'';}catch{}}else if(url.startsWith('/'))continue;try{url=decodeHtml(url);const u=new URL(url);if(!/^https?:$/.test(u.protocol)||/(^|\.)google\./i.test(u.hostname)||/(^|\.)googleusercontent\.com$/i.test(u.hostname))continue;}catch{continue;}const title=stripHtml(m[2]);if(!title||title.length<3||seen.has(url))continue;seen.add(url);const start=Math.max(0,m.index-1200),end=Math.min(html.length,m.index+m[0].length+1800),context=html.slice(start,end);const snippets=[...context.matchAll(/<(?:div|span)[^>]*>([\s\S]{40,500}?)<\/(?:div|span)>/gi)].map(x=>stripHtml(x[1])).filter(x=>x.length>45&&x.length<500);const snippet=snippets.sort((a,b)=>Math.abs(a.length-180)-Math.abs(b.length-180))[0]||'Результат поиска Google';out.push({title,url,snippet,site:'Google'});if(out.length>=5)break;}return out;})(),
  (async()=>{const r=await fetch('https://ru.wikipedia.org/w/api.php?action=query&list=search&srsearch='+encodeURIComponent(q)+'&srprop=snippet&format=json&origin=*&srlimit=4',{headers,signal:AbortSignal.timeout(20000)});if(!r.ok)throw new Error('Wikipedia '+r.status);const data=await r.json();return (data.query?.search||[]).map(x=>({title:x.title,url:'https://ru.wikipedia.org/wiki/'+encodeURIComponent(x.title.replace(/ /g,'_')),snippet:stripHtml(x.snippet||''),site:'Wikipedia'}));})()
 ]);
 const all=[];for(const p of providers)if(p.status==='fulfilled')all.push(...p.value);
 const seen=new Set();return all.filter(x=>{if(seen.has(x.url))return false;seen.add(x.url);return true;}).slice(0,10);
}

const send = (res, status, data, type='application/json; charset=utf-8') => {
  res.writeHead(status, {'Content-Type': type, 'Cache-Control':'no-store','Access-Control-Allow-Origin':'*','Access-Control-Allow-Methods':'GET, POST, OPTIONS','Access-Control-Allow-Headers':'Content-Type'});
  res.end(type.startsWith('application/json') ? JSON.stringify(data) : data);
};

function extractCity(message) {
  let city = String(message || '')
    .toLocaleLowerCase('ru-RU').replace(/ё/g,'е')
    .replace(/^(?:а\s+)?(?:скажи\s+)?/i, '')
    .replace(/\b(?:котор(?:ый|ое)\s+час|сколько\s+(?:(?:сейчас|щас)\s+)?врем(?:я|ени)|врем(?:я|ени)\s+(?:сейчас|щас)|котор(?:ое|ый)\s+сейчас\s+время|час(?:ы)?\s+сейчас|сейчас\s+время)\b/ig, ' ')
    .replace(/\b(?:какая|какая сейчас|какая там|что за)\s+/ig, ' ')
    .replace(/\b(?:погод[ауые]?|температур[ауые]?|дожд[ья]?|снег|ветер|прогноз|сколько градусов)\b/ig, ' ')
    .replace(/\b(?:и|а|в|во|для|по|там|сейчас|щас|сегодня|завтра|мне|городе|городу|города|город)\b/ig, ' ')
    .replace(/[?!.:,;]/g, ' ').replace(/\s+/g, ' ').trim();
  const aliases = {
    'орле':'Орёл, Россия', 'орла':'Орёл, Россия', 'орел':'Орёл, Россия', 'орёл':'Орёл, Россия', 'городе орле':'Орёл, Россия',
    'москве':'Москва', 'санкт петербурге':'Санкт-Петербург',
    'петербурге':'Санкт-Петербург', 'спб':'Санкт-Петербург',
    'питере':'Санкт-Петербург', 'казани':'Казань',
    'екатеринбурге':'Екатеринбург', 'новосибирске':'Новосибирск',
    'краснодаре':'Краснодар', 'сочи':'Сочи',
    'лондоне':'Лондон', 'берлине':'Берлин',
    'франкфурте':'Frankfurt am Main', 'амстердаме':'Amsterdam',
    'париже':'Paris', 'риме':'Rome', 'мадриде':'Madrid',
    'барселоне':'Barcelona', 'нью йорке':'New York'
  };
  const key = city.replace(/^\s+|\s+$/g,'');
  return aliases[key] || (key.length > 1 && key.length <= 80 ? key.replace(/\b\p{L}/gu, c=>c.toLocaleUpperCase('ru-RU')) : 'Amsterdam');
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
    try { for await (const chunk of req) { body += chunk; if (body.length > 9 * 1024 * 1024) throw new Error('Фото слишком большое. Максимальный размер — 6 МБ.'); } }
    catch(e) { return send(res,400,{error:e.message}); }
    let parsed;
    try { parsed=JSON.parse(body || '{}'); } catch { return send(res,400,{error:'Некорректный JSON.'}); }
    const message = typeof parsed.message === 'string' ? parsed.message.trim() : '';
    if (!message) return send(res,400,{error:'Пустое сообщение.'});
    const imageData = typeof parsed.image === 'string' && /^data:image\/(?:jpeg|png|webp|gif);base64,/i.test(parsed.image) ? parsed.image : '';
    if (parsed.image && (!imageData || imageData.length > 8 * 1024 * 1024)) return send(res,400,{error:'Не удалось прочитать фото. Выберите JPG, PNG или WebP размером до 6 МБ.'});

    const normalized = message.toLocaleLowerCase('ru-RU');

    const videoUrls=[...message.matchAll(/https?:\/\/[^\s<>]+/gi)].map(m=>m[0].replace(/[),.!?]+$/,''));
    let videoContext='';
    const youtubeUrl=videoUrls.find(u=>extractYouTubeVideoId(u));
    const tiktokUrl=videoUrls.find(u=>{try{return /(^|\.)tiktok\.com$/i.test(new URL(u).hostname)||/^(vm|vt)\.tiktok\.com$/i.test(new URL(u).hostname);}catch{return false;}});
    if(youtubeUrl){
      try{
        const video=await fetchYouTubeTranscript(extractYouTubeVideoId(youtubeUrl));
        if(video.transcript){
          videoContext+='\n\nАНАЛИЗ ВИДЕО YOUTUBE ПО СУБТИТРАМ (не утверждай, что видел изображение; опирайся на расшифровку):\nНазвание: '+video.title+'\nЯзык субтитров: '+video.language+'\nРасшифровка: '+video.transcript+'\nОтвечай по содержанию ролика. Если просят повторить игру, создай браузерный прототип по доступным данным.';
        }else{
          videoContext+='\n\nССЫЛКА YOUTUBE: '+youtubeUrl+'\nНазвание: '+video.title+'\nОграничение: '+video.reason+'\nСкажи, что удалось узнать, не выдумывай содержание видео.';
        }
      }catch(error){
        console.error('YouTube extraction failed:',error?.message||String(error));
        videoContext+='\n\nССЫЛКА YOUTUBE: '+youtubeUrl+'\nНе удалось получить субтитры автоматически. Не выдумывай содержание.';
      }
    }
    if(tiktokUrl){
      const meta=await fetchTikTokMetadata(tiktokUrl);
      videoContext+='\n\nССЫЛКА TIKTOK: '+tiktokUrl+'\nНазвание: '+meta.title+'\nАвтор: '+(meta.author||'не определён')+'\n'+(meta.reason?'Ограничение доступа: '+meta.reason:'Страница и метаданные получены. Это не означает, что видеоряд был просмотрен.')+'\nПроанализируй доступные сведения и не утверждай, что видел кадры или слышал звук, если они не были предоставлены.';
    }
    for(const url of videoUrls.filter(u=>u!==youtubeUrl&&u!==tiktokUrl)){
      try{
        const page=await fetchPublicPage(url);
        videoContext+='\n\nСОДЕРЖИМОЕ ССЫЛКИ: '+page.url+'\nЗаголовок: '+page.title+'\nОписание: '+(page.description||'нет')+'\nТекст страницы/материала: '+(page.text||'текст страницы недоступен')+'\nИспользуй извлечённое содержимое для ответа на вопрос пользователя. Если это видео, не выдавай описание страницы за просмотр самого видео.';
      }catch(error){
        console.error('URL extraction failed:',url,error?.message||String(error));
        videoContext+='\n\nПОЛЬЗОВАТЕЛЬ ПРИСЛАЛ ССЫЛКУ: '+url+'\nНе удалось открыть страницу автоматически: '+(error?.message||'ошибка доступа')+'. Не выдумывай содержимое; кратко объясни ограничение.';
      }
    }

    // Safe phone-number metadata only: no reverse lookup of private identity or accounts.
    const asksPhoneInfo = /(?:проверь|проверить|определи|определить|что за|информация о)\s*(?:этот\s*)?(?:номер|телефон)|(?:номер|телефон).{0,30}(?:оператор|страна|регион|проверь|определи)/i.test(normalized);
    if (asksPhoneInfo) {
      const candidate = message.match(/(?:\+?\d[\d\s().-]{6,}\d)/)?.[0];
      if (!candidate) return send(res,200,{answer:'Назовите номер телефона целиком, например: плюс семь, девятьсот...'}); 
      const phone = parsePhoneNumberFromString(candidate, 'RU');
      if (!phone) return send(res,200,{answer:'Не удалось распознать номер. Проверьте цифры и попробуйте ещё раз.',source:'phone-metadata'});
      const valid = phone.isValid();
      const possible = phone.isPossible();
      const typeNames = {MOBILE:'мобильный',FIXED_LINE:'стационарный',FIXED_LINE_OR_MOBILE:'стационарный или мобильный',TOLL_FREE:'бесплатный',PREMIUM_RATE:'платный сервисный',VOIP:'интернет-телефония',UNKNOWN:'неизвестный'};
      const country = phone.country || 'не определена';
      const lines = [
        'Проверка номера: ' + phone.formatInternational(),
        'Страна: ' + country,
        'Формат: ' + (valid ? 'номер соответствует плану нумерации' : possible ? 'возможен, но не подтверждён' : 'номер выглядит некорректным'),
        'Тип: ' + (typeNames[phone.getType()] || 'не удалось определить')
      ];
      lines.push('Оператор и точный регион по одному номеру надёжно не подтверждаются.');
      lines.push('Публичные упоминания номера:');
      let publicMatches = [];
      try {
        const query = '"' + phone.formatInternational() + '" (компания OR организация OR объявление OR мошенничество OR спам OR отзывы)';
        const found = await searchWeb(query);
        const sensitive = /паспорт|снилс|инн|дата рождения|адрес проживания|домашний адрес|утечк|база данных граждан/i;
        publicMatches = found.filter(x => !sensitive.test((x.title || '') + ' ' + (x.snippet || '')))
          .filter(x => !/leak|dump|dox|слив|пробив|passport|snils/i.test((x.title || '') + ' ' + (x.url || '')))
          .slice(0,6);
      } catch (error) { console.error('Phone public search failed:', error.message); }
      if (publicMatches.length) {
        lines.push('Найденные открытые страницы (это совпадения в поиске, а не подтверждение владельца):');
        publicMatches.forEach((item, i) => lines.push((i+1) + '. ' + item.title + ' — ' + item.url + (item.snippet ? '\\n' + item.snippet : '')));
      } else {
        lines.push('Надёжных публичных упоминаний номера не найдено. Это не означает, что у номера нет владельца или жалоб.');
      }
      lines.push('Сведения о частном лице, паспортные данные, СНИЛС, ИНН, дата рождения, адреса и закрытые аккаунты не собираются. Проверяйте каждое совпадение по первоисточнику.');
      return send(res,200,{answer:lines.join('\n'),source:'phone-public-report',valid,possible,country,results:publicMatches.map(({title,url,site})=>({title,url,site}))});
    }
    const asksWeather = /(погод|температур|дожд|снег|ветер|прогноз)/i.test(normalized);
    const asksTime = /(?:котор(?:ый|ое)\s+(?:сейчас\s+)?час|сколько\s+(?:(?:сейчас|щас)\s+)?врем(?:я|ени)|актуальн\w*\s+врем\w*|текущ\w*\s+врем\w*|врем\w*\s+(?:сейчас|щас|там)|час(?:ы)?\s+сейчас|сейчас\s+время|\bврем\w*\b)/i.test(normalized);

    if (asksWeather || asksTime) {
      // Russian declensions of Орёл: Орёл, Орле, Орла, Орлу, Орлом.
      const isOryol = /(^|[^а-яё])ор(?:[её]л|л)(?:е|а|у|ом)?(?=$|[^а-яё])/i.test(normalized);
      const city = isOryol ? 'Орёл' : extractCity(message).replace(/\s*\([^)]*\)/g,'').trim();
      const explicitCity = /\b(?:в|во|городе|для)\s+[а-яёa-z]/i.test(normalized)
        || /\b(?:ор(?:[её]л|л)(?:е|а|у|ом)?|москв|амстердам|лондон|берлин|париж|рим|казан|питер|санкт-петербург|новосибирск|екатеринбург|сочи|краснодар|токио|дубай|нью-йорк)\b/i.test(normalized);
      // Oryol is always on Moscow time (UTC+3); no geocoding is needed for time-only requests.
      if (asksTime && !asksWeather && isOryol) {
        const localTime = formatRussianTime('Europe/Moscow');
        return send(res,200,{answer:'В Орле сейчас ' + localTime + ' (московское время, UTC+3).',source:'live-time',timeZone:'Europe/Moscow'});
      }
      if (asksTime && !asksWeather && !explicitCity) {
        const requestedZone = typeof parsed.deviceTimeZone === 'string' ? parsed.deviceTimeZone : '';
        let zone = 'Europe/Moscow';
        try { if (requestedZone && new Intl.DateTimeFormat('ru-RU',{timeZone:requestedZone}).resolvedOptions().timeZone) zone=requestedZone; } catch {}
        const localTime = formatRussianTime(zone);
        return send(res,200,{answer:'По местному времени телефона сейчас ' + localTime + '.',source:'live-time',timeZone:zone});
      }
      try {
        const geoRes = await fetch('https://geocoding-api.open-meteo.com/v1/search?name=' + encodeURIComponent(city) + '&count=10&language=ru&format=json', {signal:AbortSignal.timeout(20000)});
        if (!geoRes.ok) throw new Error('Geocoding request failed');
        const geo = await geoRes.json();
        const place = (geo.results||[]).find(x=>/Ор[её]л/i.test(x.name||'')&&x.country_code==='RU') || geo.results?.[0];
        if (!place) return send(res,200,{answer:'Не удалось определить город «' + city + '» в погодном сервисе. Назовите город ещё раз, пожалуйста.',source:'weather-unavailable'});
        const parts = [];
        const localTime = formatRussianTime(place.timezone);
        if (asksTime) parts.push('В городе ' + place.name + ' сейчас ' + localTime + '.');
        if (asksWeather) {
          const weatherUrl = 'https://api.open-meteo.com/v1/forecast?latitude=' + place.latitude + '&longitude=' + place.longitude + '&current=temperature_2m,apparent_temperature,relative_humidity_2m,precipitation,weather_code,wind_speed_10m&timezone=auto';
          let weatherData = null;
          let primaryWeatherError = '';
          try {
            const wxRes = await fetch(weatherUrl, {signal:AbortSignal.timeout(20000)});
            if (!wxRes.ok) throw new Error('Open-Meteo HTTP ' + wxRes.status + ': ' + (await wxRes.text()).slice(0,200));
            weatherData = await wxRes.json();
            if (!weatherData.current || typeof weatherData.current.temperature_2m !== 'number') throw new Error('Open-Meteo returned incomplete current conditions');
          } catch (error) {
            primaryWeatherError = error?.message || String(error);
            console.error('Open-Meteo weather failed:', primaryWeatherError);
          }
          let c;
          let weatherText;
          if (weatherData) {
            c = weatherData.current;
            const descriptions = {0:'ясно',1:'преимущественно ясно',2:'переменная облачность',3:'пасмурно',45:'туман',48:'изморозь',51:'небольшая морось',53:'морось',55:'сильная морось',61:'небольшой дождь',63:'дождь',65:'сильный дождь',71:'небольшой снег',73:'снег',75:'сильный снег',80:'ливень',81:'сильные ливни',82:'очень сильные ливни',95:'гроза',96:'гроза с градом',99:'сильная гроза с градом'};
            weatherText = (descriptions[c.weather_code] || 'условия переменчивые') + ', температура ' + Math.round(c.temperature_2m) + '°C, ощущается как ' + Math.round(c.apparent_temperature) + '°C, влажность ' + c.relative_humidity_2m + '%, ветер ' + Math.round(c.wind_speed_10m) + ' км/ч';
          } else {
            const fallbackUrl = 'https://wttr.in/' + encodeURIComponent(place.name) + '?format=j1';
            const fallbackRes = await fetch(fallbackUrl, {headers:{'User-Agent':'JARVIS/1.0'},signal:AbortSignal.timeout(20000)});
            if (!fallbackRes.ok) throw new Error('Both weather providers failed; Open-Meteo: ' + primaryWeatherError + '; wttr.in HTTP ' + fallbackRes.status);
            const fallback = await fallbackRes.json();
            const current = fallback.current_condition?.[0];
            if (!current || !current.temp_C) throw new Error('Fallback weather provider returned incomplete data');
            const desc = current.lang_ru?.[0]?.value || current.weatherDesc?.[0]?.value || 'условия переменчивые';
            weatherText = desc.toLocaleLowerCase('ru-RU') + ', температура ' + Math.round(Number(current.temp_C)) + '°C, ощущается как ' + Math.round(Number(current.FeelsLikeC)) + '°C, влажность ' + current.humidity + '%, ветер ' + Math.round(Number(current.windspeedKmph)) + ' км/ч';
          }
          parts.push('Погода в ' + place.name + ': ' + weatherText + '.');
        }
        return send(res,200,{answer:parts.join(' ')});
      } catch (error) {
        console.error('Weather/time primary source failed:', error?.message || error);
        return send(res,502,{error:asksWeather ? 'Сейчас не удалось получить актуальные данные о погоде. Попробуйте немного позже.' : 'Сейчас не удалось получить данные о времени. Проверьте подключение и попробуйте ещё раз.'});
      }
    }

    if (/(?:баз[аеуы] знан|офлайн|offline|локальн\w* поиск|найди в базе)/i.test(normalized)) {
      const results = searchKnowledge(message);
      const answer = results.length
        ? 'Нашёл в локальной офлайн-базе знаний:\\n\\n' + results.map((item,i)=>(i+1)+'. '+item.title+'\\n'+item.content).join('\\n\\n')
        : 'В локальной базе пока нет подходящей статьи. Попробуйте запросить: искусственный интеллект, компьютер, JavaScript, HTML и CSS, интернет, API, кибербезопасность, GPS, электричество или Солнечная система.';
      return send(res,200,{answer,source:'offline-knowledge-base',results:results.map(x=>x.title)});
    }

    if (!key) return send(res,503,{error:'Не настроен ключ OpenRouter. Добавьте OPENROUTER_API_KEY в переменные окружения Render.'});
    const capabilityQuestion = /(?:можешь|умеешь|способен|есть ли у тебя|у тебя есть).{0,90}(?:искать|поиск|интернет|сайт|источник)|(?:искать|поиск).{0,90}(?:конкретн\w* сайт|разн\w* сайт|интернет|источник)|доступ.{0,50}интернет/i.test(normalized);
    const wantsWebSearch = parsed.research===true || /(?:найди|найти|поищи|поищите|поиск(?:ай)?|ищи|искать информацию|найди информацию|поищи информацию|информаци[юя].{0,80}(?:сайт|интернет|источник)|по конкретн\w* сайт|по разн\w* сайт|на конкретн\w* сайт|на разных сайтах|в интернете|в сети|последни[ея] новост|актуальн\w* (?:данн|информац)|источники|сравни.{0,40}сайт)/i.test(normalized) && !capabilityQuestion;
    if (Date.now() < freeModelRateLimitedUntil && !imageData && !wantsWebSearch && parsed.research !== true)
      return send(res,200,{answer:offlineFallback(message),source:'offline-fallback'});
    if (capabilityQuestion && !wantsWebSearch)
      return send(res,200,{answer:'Да, сэр. J.A.R.V.I.S. может искать информацию в интернете через сервер: проверять результаты DuckDuckGo и Bing, а также русскую Википедию. Назовите тему или сайт и скажите «Найди информацию…». Для поиска нужно подключение к интернету.',source:'web-search-capability'});
    let webSources=[];
    if(wantsWebSearch){
      try{webSources=await searchWeb(message);}
      catch(error){console.error('Web search failed:',error.message);return send(res,502,{error:'Не удалось выполнить поиск по сайтам. Попробуйте ещё раз или выключите поиск в меню «＋».'});}
      if(!webSources.length)return send(res,200,{answer:'Поиск не нашёл подходящих страниц по этому запросу. Попробуйте уточнить тему или переформулировать запрос.',sources:[]});
    }
    const researchContext=webSources.length?'\\n\\nРЕЗУЛЬТАТЫ ПОИСКА В ИНТЕРНЕТЕ (используй как источники, сопоставь сведения и не выдумывай факты):\\n'+webSources.map((x,i)=>(i+1)+'. '+x.title+' ('+x.site+')\\nURL: '+x.url+'\\nФрагмент: '+x.snippet).join('\\n\\n')+'\\n\\nВ конце ответа добавь раздел «Источники» со ссылками на реально использованные URL. Если источники расходятся, укажи это. Не утверждай, что прочитал полные страницы: поиск вернул заголовки и фрагменты.':'';
    const voicePrompt='Ты — J.A.R.V.I.S., быстрый разговорный ИИ-помощник. Отвечай естественно, по-русски и прямо на вопрос. Для голосового диалога отвечай максимально быстро и кратко: обычно 1–2 короткими предложениями, без вступления, повторов и лишних деталей. Для простого вопроса — один прямой ответ. Если запрос понятен с учётом контекста и возможных ошибок распознавания речи — сразу отвечай, не проси повторить. Если действительно не хватает важной детали — задай один короткий вопрос. Обращайся «сэр» редко. Не выдумывай факты.';
    const cleanTextInstruction='\\nВАЖНО: отвечай только обычным текстом без Markdown-разметки. Не ставь символы звёздочек, решёток, обратных кавычек, маркеров списков или декоративной разметки. Заголовки оформляй обычной строкой. Ссылки на источники пиши обычным URL.';
    const messages=[{role:'system',content:(parsed.voice===true?voicePrompt:prompt)+cleanTextInstruction+(parsed.research?'\\nДля интернет-поиска используй только предоставленные найденные источники, давай ссылки и отмечай ограничения.':'')+videoContext}];
    for (const item of (Array.isArray(parsed.history)?parsed.history.slice(-8):[]))
      if (item && ['user','assistant'].includes(item.role) && typeof item.content==='string')
        messages.push({role:item.role,content:item.content.slice(0,1600)});
    if(researchContext)messages.push({role:'system',content:researchContext});
    messages.push({role:'user',content:imageData ? [{type:'text',text:message.slice(0,4000) || 'Реши и объясни задание на фото.'},{type:'image_url',image_url:{url:imageData,detail:'high'}}] : message.slice(0,4000)});
    try {
      const upstream=await fetch('https://openrouter.ai/api/v1/chat/completions',{
        method:'POST',
        headers:{'Authorization':'Bearer '+key,'Content-Type':'application/json','X-Title':'J.A.R.V.I.S.'},
        body:JSON.stringify({model,messages,temperature:0.2,max_tokens:parsed.voice===true?160:3200,stream:true}),
        signal:AbortSignal.timeout(30000)
      });
      if (!upstream.ok) {
        const data=await upstream.json().catch(()=>({}));
        const providerMessage=data?.error?.message || 'unknown error';
        console.error('AI provider request failed:', upstream.status, providerMessage);
        if (upstream.status === 429 && /free-models-per-day|rate.?limit/i.test(providerMessage)) {
          freeModelRateLimitedUntil = Date.now() + 30 * 60 * 1000;
          if (!imageData && parsed.research !== true)
            return send(res,200,{answer:offlineFallback(message),source:'offline-fallback'});
          return send(res,429,{error:'Исчерпан дневной лимит бесплатной онлайн-модели OpenRouter. Фото и интернет-поиск снова заработают после сброса лимита или подключения платной модели.',code:'FREE_MODEL_DAILY_LIMIT'});
        }
        return send(res,502,{error:'AI-провайдер отклонил запрос ('+upstream.status+'): '+providerMessage});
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
            if(piece){fullAnswer+=piece;}
          } catch {}
        }
      }
      buffer+=decoder.decode();
      if(buffer.startsWith('data:')) { const payload=buffer.slice(5).trim(); if(payload && payload!=='[DONE]') { try { const event=JSON.parse(payload); const delta=event.choices?.[0]?.delta?.content ?? event.choices?.[0]?.message?.content; const piece=typeof delta==='string'?delta:Array.isArray(delta)?delta.map(p=>typeof p==='string'?p:(p.text||'')).join(''):''; if(piece){fullAnswer+=piece;} } catch {} } }
      const finalAnswer = cleanAnswer(fullAnswer);
      if(!finalAnswer && !res.destroyed) res.end('Модель не вернула текстовый ответ. Попробуйте отправить запрос ещё раз.');
      else if(!res.destroyed) res.end(finalAnswer);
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
