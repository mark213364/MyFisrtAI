import "dotenv/config";
import mineflayer from "@wp2508/mineflayer";
import { pathfinder } from "mineflayer-pathfinder";
import { RelationshipStore } from "./relationships.js";
import { assessRetaliation } from "./policy.js";
import { detectBotMention, PlayerChatContext } from "./chat-context.js";

const required=["MC_HOST","MC_CONTROL_URL","MC_AGENT_TOKEN"];
for(const key of required) if(!process.env[key]) { console.error("Missing required environment variable: "+key); process.exit(1); }

const auth=(process.env.MC_AUTH||"offline").trim().toLowerCase();
if(!["offline","microsoft"].includes(auth)) { console.error("MC_AUTH must be offline or microsoft."); process.exit(1); }
if(auth==="offline") console.warn("OFFLINE AUTH: names are not cryptographically verified on online-mode=false servers.");

const relationships=new RelationshipStore();
const chatContext=new PlayerChatContext();
const ownerNames=new Set((process.env.BOT_OWNER_NAMES||"").split(",").map(x=>x.trim().toLowerCase()).filter(Boolean));
const controlUrl=process.env.MC_CONTROL_URL.replace(/\/$/,"")+"/api/minecraft/agent";
const token=process.env.MC_AGENT_TOKEN;
let bot=null, currentNickname=null, desiredEnabled=false, lastError="";
let stopping=false, pollBusy=false;

async function control(method,body) {
  const response=await fetch(controlUrl,{method,headers:{"Authorization":"Bearer "+token,"Content-Type":"application/json","Cache-Control":"no-store"},...(body?{body:JSON.stringify(body)}:{})});
  if(!response.ok) throw new Error("Control API HTTP "+response.status);
  return response.json();
}
async function report(status,message="") {
  try { await control("POST",{status,nickname:currentNickname||"",message}); }
  catch(e) { console.error("Status report failed:",e.message); }
}
function disconnect(reason="Stopped from Telegram") {
  const old=bot; bot=null; currentNickname=null;
  if(old) { try { old.quit(reason); } catch {} }
}
function startPlayer(nickname) {
  if(bot && currentNickname===nickname) return;
  if(bot) disconnect("Nickname changed");
  currentNickname=nickname;
  console.log("Connecting Minecraft player as "+nickname);
  report("connecting").catch(()=>{});
  const client=mineflayer.createBot({
    host:process.env.MC_HOST,
    port:Number(process.env.MC_PORT||25565),
    username:nickname,
    auth,
    version:process.env.MC_VERSION||"26.3"
  });
  bot=client;
  client.loadPlugin(pathfinder);
  client.once("spawn",()=>{ if(bot!==client)return; console.log("Connected as "+client.username); report("online"); });
  client.on("chat",(username,message)=>{
    if(!username||username===client.username)return;
    const profile=relationships.get(username);
    chatContext.add(username,message);
    const mention=detectBotMention(message,client.username);
    console.log("[chat] <"+username+"> "+message.slice(0,300)+" | trust="+profile.trust+" warmth="+profile.warmth+" hostility="+profile.hostility);
    if(mention.mentioned) {
      const context=chatContext.recent(username,6);
      console.log("[mention] "+username+" mentioned "+client.username+"; addressed="+mention.addressed+"; context="+JSON.stringify(context));
      client.emit("addressedChat",{username,message,addressed:mention.addressed,request:mention.text,context});
    }
  });
  client.on("playerJoined",player=>{if(player.username!==client.username){relationships.get(player.username);console.log("[join] "+player.username);}});
  client.on("playerLeft",player=>console.log("[leave] "+player));
  client.on("health",()=>{if(client.health!==undefined&&client.health<=6)console.warn("Low health; autonomous combat remains disabled.");});
  client.on("entityHurt",entity=>{if(entity===client.entity)console.warn("Agent received damage; retaliation remains disabled.");});
  client.on("kicked",reason=>console.error("Kicked:",reason));
  client.on("error",error=>{lastError=String(error?.message||error).slice(0,180);console.error("Mineflayer error:",lastError);});
  client.on("end",()=>{if(bot===client){bot=null;currentNickname=null;report(desiredEnabled?"error":"offline",desiredEnabled?"Minecraft connection ended":"");} console.warn("Disconnected from Minecraft.");});
}
async function poll() {
  if(pollBusy||stopping)return;
  pollBusy=true;
  try {
    const config=await control("GET");
    desiredEnabled=!!config.enabled;
    const nickname=String(config.nickname||"MyFisrtAI");
    if(desiredEnabled) {
      if(!bot||currentNickname!==nickname) startPlayer(nickname);
    } else if(bot) disconnect();
    if(!bot && !desiredEnabled) await report("offline");
    if(!bot && desiredEnabled && lastError) await report("error",lastError);
  } catch(e) {
    console.error("Control polling failed:",e.message);
  } finally { pollBusy=false; }
}
console.log("Minecraft control agent started; waiting for Telegram configuration.");
await poll();
const pollTimer=setInterval(()=>{poll().catch(e=>console.error(e));},10000);
async function shutdown() {
  if(stopping)return; stopping=true; clearInterval(pollTimer); disconnect("Agent shutting down"); await report("offline"); process.exit(0);
}
process.on("SIGINT",shutdown);
process.on("SIGTERM",shutdown);

export { relationships, assessRetaliation, ownerNames, chatContext };
