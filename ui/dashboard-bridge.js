const host=document.getElementById('gallery');
const container=document.createElement('section');
container.className='case';
container.innerHTML='<div class="phone"></div>';
host.append(container);
const app={page:'home',query:'',el:container.querySelector('.phone')};
let structure='';
function signature(s){
  const {received,sent,elapsed,pinging,profiles,...rest}=s;
  return JSON.stringify({...rest,profiles:profiles.map(({latency,millis,...p})=>p)});
}
window.dashboardCounters=(elapsed,received,sent)=>{
  Object.assign(state,{elapsed,received,sent});
  if(app.page!=='home')return;
  const time=app.el.querySelector('[data-session]');
  if(time&&time.textContent!==duration(elapsed))time.textContent=duration(elapsed);
  for(const [kind,bytes] of [['down',received],['up',sent]]){
    const el=app.el.querySelector('[data-volume="'+kind+'"]');
    if(!el)continue;
    const [n,u]=volume(bytes);
    if(el.firstChild.nodeValue!==n+' ')el.firstChild.nodeValue=n+' ';
    if(el.lastChild.textContent!==u)el.lastChild.textContent=u;
  }
};
window.dashboardState=next=>{
  const nextSignature=signature(next),changed=nextSignature!==structure;
  structure=nextSignature;state=next;base=next.profiles;
  if(changed)render(app,false);
  else {
    window.dashboardCounters(state.elapsed,state.received,state.sent);
    const profiles=new Map(base.map(p=>[p.id,p]));
    for(const row of app.el.querySelectorAll('[data-select]')){
      const p=profiles.get(row.dataset.select);if(!p)continue;
      const value=row.querySelector('.latency');
      value.innerHTML=pingLabel(p)+(state.selected===p.id?I('check'):'');
      value.classList.toggle('ok',p.latency==='OK'&&p.millis<=300);
    }
    const ping=app.el.querySelector('.ping-action');
    if(ping)ping.setAttribute('aria-busy',String(state.pinging));
    const all=app.el.querySelector('.textbutton[data-act="ping"]');
    if(all)all.innerHTML=I('signal')+(state.pinging?'Остановить':'Проверить все');
  }
};
window.dashboardImport=()=>openImport(app,'menu');
window.dashboardClipboard=text=>{
  const field=app.el.querySelector('.modal-scrim .import-field');
  if(!field)return;
  if(text){field.value=text;app.el.querySelector('.import-error').textContent=''}
  else app.el.querySelector('.import-error').textContent='Буфер пуст. Вставьте текст вручную.';
};
window.dashboardBack=()=>{
  if(app.el.querySelector('.modal-scrim')){closeImport(app);return true}
  if(app.page!=='home'){app.page='home';render(app);return true}
  return false;
};
app.el.addEventListener('click',event=>{
  const button=event.target.closest('button');
  if(!button)return;
  if(button.dataset.page){app.page=button.dataset.page;render(app);return}
  if(button.dataset.select!==undefined){command('select',button.dataset.select);app.page='home';render(app);return}
  const action=button.dataset.act;
  if(action==='add'){openImport(app,'menu',button);return}
  if(['russian','chrome','auto'].includes(action)){command(action,!state[action]);return}
  if(action)command(action);
});
app.el.addEventListener('input',event=>{
  if(event.target.classList.contains('search')){
    app.query=event.target.value;
    app.el.querySelector('[data-list]').innerHTML=serverRows(app);
  }
});
render(app);
command('ready');
