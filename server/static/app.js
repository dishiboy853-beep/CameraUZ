const $ = (id) => document.getElementById(id);
let ws, torchOn = false, selectedQuality = "hd";
async function init(){
  const r = await fetch("/api/status"); const s = await r.json();
  $("roomId").textContent = s.room_id;
  connectDashboard(s.room_id);
}
function connectDashboard(room){
  const proto = location.protocol === "https:" ? "wss" : "ws";
  ws = new WebSocket(`${proto}://${location.host}/ws/dashboard/${room}`);
  ws.onopen = () => { $("statusDot").style.background="#48d597"; $("statusText").textContent="Server ulandi"; };
  ws.onclose = () => { $("statusDot").style.background="#d69b45"; $("statusText").textContent="Qayta ulanmoqda..."; setTimeout(()=>connectDashboard(room),1800); };
  ws.onmessage = (ev) => {
    const m = JSON.parse(ev.data);
    if(m.type==="frame"){
      $("video").src = "data:image/jpeg;base64,"+m.data;
      $("video").style.display="block"; $("placeholder").style.display="none";
      $("videoState").textContent="AI tahlili faol"; $("resolution").textContent="AI processed stream";
    } else if(m.type==="phone_status"){
      $("connectionText").textContent=m.connected?"Telefon ulandi":"Telefon ulanmagan";
      $("connectionText").style.color=m.connected?"#5fe0a3":"#f0b66a";
      $("connectionHint").textContent=m.connected?"Video oqimi kutilmoqda":"Android ilovasidan shu Room ID bilan ulang.";
    } else if(m.type==="notice"||m.type==="error"){
      $("connectionHint").textContent=m.message;
    }
  };
}
function send(obj){ if(ws && ws.readyState===WebSocket.OPEN) ws.send(JSON.stringify(obj)); }
$("copyRoom").onclick=()=>navigator.clipboard?.writeText($("roomId").textContent);
$("switchCamera").onclick=()=>send({type:"switch_camera"});
$("torch").onclick=()=>{torchOn=!torchOn;send({type:"torch",enabled:torchOn});$("torch").style.color=torchOn?"#ffc45d":"#62dfa4";};
$("nightVision").onchange=e=>send({type:"night_vision",enabled:e.target.checked});
document.querySelectorAll(".quality-btn").forEach(b=>b.onclick=()=>{
  document.querySelectorAll(".quality-btn").forEach(x=>x.classList.remove("active"));
  b.classList.add("active"); selectedQuality=b.dataset.quality;
  $("resolution").textContent=selectedQuality==="fhd"?"1920 × 1080 requested":"1280 × 720 requested";
});
init().catch(e=>{$("statusText").textContent="Server xatosi: "+e.message;});
