const tg=window.Telegram?.WebApp;
tg?.ready();
tg?.expand();
const list=document.querySelector("#plugin-list");
let plugins=[];
let tab="all";
const icons={github:"⌘",cloudflare:"☁","web-search":"⌕",gemini:"✦","3d-studio":"◇"};
const headers={"Content-Type":"application/json","X-Telegram-Init-Data":tg?.initData||""};
async function api(url,options={}) {
  const r=await fetch(url,{...options,headers:{...headers,...(options.headers||{})},cache:"no-store"});
  const data=await r.json().catch(()=>({error:"Некорректный ответ сервера"}));
  if(!r.ok) throw new Error(data.error||("HTTP "+r.status));
  return data;
}
async function load(){
  list.textContent="Загружаю персональные плагины…";
  try { const data=await api("/api/plugins"); plugins=data.plugins||[]; render(); }
  catch(e){ list.textContent=e.message==="Открой приложение через Telegram."?"Открой /plugins через кнопку в Telegram-боте.":"Не удалось загрузить плагины: "+e.message; }
}
function makeButton(label,action,p,primary=false){
  const b=document.createElement("button");b.className="action"+(primary?" primary":"");b.textContent=label;
  b.addEventListener("click",async()=>{b.disabled=true;const old=b.textContent;b.textContent="…";try{await api("/api/plugins",{method:"POST",body:JSON.stringify({action,pluginId:p.id})});await load();}catch(e){b.disabled=false;b.textContent=old;alert(e.message);}});
  return b;
}
function render(){
  list.replaceChildren();
  const shown=plugins.filter(p=>tab==="all"||(tab==="installed"&&p.installed));
  if(!shown.length){list.textContent=tab==="installed"?"У тебя пока нет установленных плагинов.":"Каталог пуст.";return;}
  for(const p of shown){
    const card=document.createElement("article");card.className="plugin";
    const glyph=document.createElement("div");glyph.className="glyph";glyph.textContent=icons[p.id]||"◇";
    const info=document.createElement("div");
    const name=document.createElement("div");name.className="name";name.textContent=p.name;
    const desc=document.createElement("div");desc.className="desc";desc.textContent=p.description;
    const meta=document.createElement("div");meta.className="meta";meta.textContent=p.category+" · Разрешения: "+(p.permissions||[]).join(", ");
    const status=document.createElement("div");status.className="status";status.textContent=p.installed?(p.enabled?"Установлен · включён":"Установлен · выключен"):"Доступен для установки";
    info.append(name,desc,meta,status);card.append(glyph,info);
    const actions=document.createElement("div");actions.className="actions";
    if(!p.installed) actions.append(makeButton("Установить","install",p,true));
    else {
      actions.append(makeButton(p.enabled?"Отключить":"Включить",p.enabled?"disable":"enable",p));
      actions.append(makeButton("Удалить","uninstall",p));
    }
    card.append(actions);list.append(card);
  }
}
document.querySelectorAll(".tab").forEach(b=>b.addEventListener("click",()=>{tab=b.dataset.tab;document.querySelectorAll(".tab").forEach(x=>x.classList.toggle("active",x===b));render();}));
load();