// Native state is the single source of truth. Provider strings are escaped before inserting HTML.
let state={profiles:[],selected:'',phase:'OFF',elapsed:0,received:-1,sent:-1,expiresAt:-1,
  expiryTitle:'Подписка',expiryDetail:'Срок не указан',expiryTone:'NORMAL',
  upload:-1,download:-1,total:-1,subscription:false,updated:0,busy:false,pinging:false,
  russian:true,chrome:true,auto:false,notifications:false,message:''};
let base=[];
const system='';
const labels=[['home','Главная','home'],['tariff','Тариф','bag'],['events','Уведомления','bell'],['settings','Настройки','gear']];
const esc=value=>String(value??'').replace(/[&<>"']/g,char=>({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[char]));
const selected=()=>state.shown||base.find(p=>p.id===state.selected)||base[0];
const command=(action,value='')=>window.XKitty.command(action,String(value));
function flag(p){
  if(!p)return '<span class="flag f-lte">'+I('globe')+'</span>';
  const mark=p.mark.toLowerCase();
  if(['nl','fi','se','de','ru'].includes(mark))return '<span class="flag f-'+mark+'"></span>';
  if(mark==='auto')return '<span class="flag f-auto">'+I('bolt')+'</span>';
  if(/^[a-z]{2}$/.test(mark))return '<span class="flag f-emoji">'+String.fromCodePoint(...[...mark.toUpperCase()].map(x=>127397+x.charCodeAt(0)))+'</span>';
  return '<span class="flag f-lte">'+I('globe')+'</span>';
}
function volume(bytes){
  if(bytes<0||!Number.isFinite(bytes))return ['—',''];
  let unit=0,value=bytes;
  while(value>=1000&&unit<5){value/=1000;unit++}
  return [value.toLocaleString('ru-RU',{maximumFractionDigits:unit===0?0:1}),['Б','КБ','МБ','ГБ','ТБ','ПБ'][unit]];
}
function formattedVolume(bytes){const [n,u]=volume(bytes);return n+(u?' '+u:'')}
function duration(seconds){return [Math.floor(seconds/3600),Math.floor(seconds/60)%60,seconds%60].map(n=>String(n).padStart(2,'0')).join(':')}
function subTraffic(){
  const used=state.upload>=0&&state.download>=0?formattedVolume(state.upload+state.download):'Трафик не указан';
  return state.total===0?'Безлимит · '+used:state.total>0?used+' из '+formattedVolume(state.total):used;
}
function pingLabel(p){
  if(p.latency==='OK')return esc(p.millis)+' мс';
  if(p.latency==='GROUP')return p.millis>=0?'мин. '+esc(p.millis)+' мс':'н/д';
  if(p.latency==='TIMEOUT')return 'Тайм-аут';
  if(p.latency==='FAILED'||p.latency==='UNSUPPORTED')return 'н/д';
  return state.pinging?'…':'— мс';
}
function serverRow(a,p){
  const active=state.selected===p.id;
  return '<button class="server '+(active?'active':'')+'" data-select="'+esc(p.id)+'" aria-label="'+esc(p.name+', '+p.detail)+'">'+flag(p)+
    '<span class="description"><span class="name">'+esc(p.name)+'</span><span class="detail" style="display:block">'+esc(p.detail)+'</span></span>'+
    '<span class="latency '+(p.latency==='OK'&&p.millis<=300?'ok':'')+'">'+pingLabel(p)+(active?I('check'):'')+'</span></button>';
}
function serverRows(a){const q=(a.query||'').trim().toLowerCase();return base.filter(p=>!q||(p.name+' '+p.detail+' '+p.location).toLowerCase().includes(q)).map(p=>serverRow(a,p)).join('')}
function stat(type,bytes){
  const [number,unit]=volume(bytes);
  return '<div class="stat"><div class="stat-label">'+I(type)+(type==='down'?'Получено':'Отправлено')+
    '</div><strong data-volume="'+type+'">'+number+' <small>'+unit+'</small></strong></div>';
}
function badge(){
  if(state.expiryTone==='EXPIRED')return '<span class="badge expired">Истекла</span>';
  if(state.expiryTone==='SOON')return '<span class="badge soon">Скоро истекает</span>';
  if(state.expiresAt<0)return '';
  return '<span class="badge">Активна</span>';
}
function subTop(){
  const date=state.subscription?state.expiryTitle+' · '+state.expiryDetail:'Ручной список';
  return '<div class="subscription"><div class="subtop"><span class="dot"></span><div class="subinfo"><div class="name">xKitty VPN</div>'+
    '<div class="subdate">'+esc(date)+'</div></div><div class="sub-actions">'+
    '<button class="ping-action" data-act="ping" aria-label="Проверить задержку всех серверов по TCP" aria-busy="'+state.pinging+'">'+I('gauge')+'</button>'+
    (state.subscription?'<button class="refresh" data-act="refresh" aria-label="Обновить подписку" '+(state.busy?'disabled':'')+'>'+I('refresh')+'</button>':'')+
    '</div></div><div class="subline"><span>'+esc(subTraffic())+'</span>'+badge()+'</div></div>';
}
function head(name,action=''){return '<div class="header"><h1 class="heading" style="margin:0">'+name+'</h1>'+action+'</div>'}
function feedback(){const text=state.message||state.reachability;return text?'<div role="status" class="native-feedback">'+esc(text)+'</div>':''}
function home(a){
  const p=selected(),phase=state.phase,on=phase==='ON',paused=phase==='PAUSED';
  const title={OFF:'Отключено',ON:'Подключено',STARTING:'Подключаемся…',STOPPING:'Отключаемся…',PAUSED:'На паузе',ERROR:'Ошибка VPN'}[phase]||'Отключено';
  const action=on?'Отключить VPN':paused?'Продолжить VPN':phase==='STARTING'?'Отменить':p?'Подключить VPN':'Добавить подписку';
  const session=on||paused?'Сессия <span data-session>'+duration(state.elapsed)+'</span>':phase==='OFF'?'Нажмите, чтобы подключить VPN':'';
  return '<div class="header"><div class="brand">'+cat+'xKitty<small>VPN</small></div><button class="round" data-act="add" aria-label="Добавить подписку">'+I('plus')+
    '</button></div><div class="hero '+(on?'on':'')+'"><button class="power" data-act="power" aria-label="'+action+'" '+(phase==='STOPPING'?'disabled':'')+
    '><span class="arc"></span><span class="track"></span><span class="indicator"></span><span class="power-core">'+I('power')+
    '</span></button><h1 class="state" aria-label="'+(on?'VPN подключён':phase==='OFF'?'VPN выключен':title)+'"><span class="dot"></span>'+title+
    '</h1><p class="session">'+session+'</p>'+(paused?'<button class="textbutton" data-act="stop">Отключить VPN</button>':'')+'</div>'+
    '<button class="selected" data-'+(p?'page="servers"':'act="add"')+' aria-label="'+(p?'Выбрать сервер. Сейчас '+esc(p.name):'Добавить подписку')+'">'+flag(p)+
    '<span class="description"><span class="name">'+(p?esc(p.name):'Серверы не добавлены')+'</span><span class="detail" style="display:block">'+(p?esc(p.detail):'Добавить подписку')+
    '</span></span>'+I('right','chev')+'</button><div class="stats">'+stat('down',state.received)+stat('up',state.sent)+'</div>'+feedback()+
    '<div class="sectionhead"><h3>Мои подписки</h3></div>'+
    (base.length?'<div class="panel glass-list">'+subTop()+'<div class="serverlist">'+base.map(p=>serverRow(a,p)).join('')+'</div></div>':
      '<button class="cta secondary" data-act="add">'+I('plus')+'Добавить подписку</button>');
}
function servers(a){
  return head('Серверы','<button class="round" data-page="home" aria-label="На главную">'+I('home')+'</button>')+
    '<div class="sectionhead" style="margin-top:12px"><span class="eyebrow">'+base.length+' профилей · xKitty VPN</span><button class="textbutton" data-act="ping">'+I('signal')+
    (state.pinging?'Остановить':'Проверить все')+'</button></div><input class="search" value="'+esc(a.query||'')+'" placeholder="Поиск сервера" aria-label="Поиск сервера">'+
    feedback()+'<div class="panel glass-list"><div class="serverlist" data-list>'+serverRows(a)+'</div></div>'+
    (state.subscription?'<button class="cta secondary" data-act="refresh" '+(state.busy?'disabled':'')+'>'+I('refresh')+'Обновить подписку</button>':'');
}
function tariff(){
  const plan=base.length?'<div class="panel summary"><div class="eyebrow">Текущий план</div><h3>xKitty VPN</h3>'+badge()+
     '<div class="expirybig" style="font-size:23px">'+esc(state.expiryDetail)+'</div><div class="eyebrow" style="margin-top:4px">'+esc(state.expiryTitle)+'</div>'+
     '<div class="summary-grid"><div><div class="eyebrow">Трафик</div><strong>'+esc(state.upload>=0&&state.download>=0?formattedVolume(state.upload+state.download):'—')+
     '</strong></div><div><div class="eyebrow">Лимит</div><strong>'+esc(state.total===0?'Безлимит':state.total>0?formattedVolume(state.total):'Не указан')+'</strong></div></div></div>':
     '<div class="panel summary">Подписка не добавлена</div>';
  return head('Тариф')+plan+
    (state.renew?'<button class="cta" data-act="renew">'+I('calendar')+'Открыть подписку</button>':'')+
    (state.support?'<button class="cta secondary" data-act="support">'+I('chat')+'Чат поддержки</button>':'')+
    '<div class="sectionhead" style="margin-top:25px"><h3>Управление подпиской</h3></div><div class="panel">'+
    (state.subscription?setting('refresh',state.busy?'Обновляем подписку…':'Обновить подписку','Автообновление каждый час','refresh'):'')+
    setting('plus','Добавить подписку','Импорт ссылки или ключа','add')+'</div>'+feedback();
}
function setting(icon,title,detail,action,toggle){
  return '<button class="setting '+(action==='remove'?'danger':'')+'" data-act="'+action+'" '+(toggle===undefined?'':'aria-pressed="'+toggle+'"')+'>'+I(icon)+
    '<span class="description"><span class="name">'+title+'</span>'+(detail?'<span class="detail" style="display:block">'+detail+'</span>':'')+'</span>'+
    (toggle===undefined?I('right','chev'):'<span class="switch '+(toggle?'checked':'')+'"></span>')+'</button>';
}
function settings(){
  return head('Настройки')+'<div class="sectionhead"><h3>Подключение</h3></div><div class="panel setgroup">'+
    setting('route','Сервисы РФ напрямую','Банки, Госуслуги, сайты .ru','russian',state.russian)+
    setting('globe','Совместимость с Chrome','Настройки браузерного трафика','chrome',state.chrome)+
    setting('bolt','Автоподключение','При запуске приложения','auto',state.auto)+'</div>'+
    '<div class="sectionhead"><h3>Приложение</h3></div><div class="panel setgroup">'+
    setting('bell','Уведомления VPN','Сервер, время, пинг и действия','notifications')+
    setting('list','Журнал и диагностика','Состояние туннеля и ошибки','diagnostics')+
    setting('info','О приложении','xKitty VPN · Android','about')+'</div>'+
    (base.length?'<div class="panel danger">'+setting('trash','Удалить подписку','','remove')+'</div>':'')+'<p class="hint">xKitty VPN 2.0.2</p>'+feedback();
}
function events(){
  return head('Уведомления')+'<div class="panel"><div class="event">'+I('shield')+'<div class="description"><div class="name">'+
    (state.phase==='ON'?'VPN подключён':state.phase==='PAUSED'?'VPN на паузе':'VPN выключен')+'</div><div class="detail">'+
    esc(state.activeName||selected()?.name||'Сервер не выбран')+'</div></div></div>'+
    (state.subscription?'<div class="event">'+I('refresh')+'<div class="description"><div class="name">'+esc(state.busy?'Подписка обновляется':state.expiryTitle)+
    '</div><div class="detail">'+(state.updated?esc('Обновлено '+new Date(state.updated).toLocaleString('ru-RU')):'Автообновление каждый час')+'</div></div></div>':'')+
    '</div><button class="cta secondary" data-act="notifications">'+I('bell')+'Настроить уведомления</button>'+feedback();
}
