package com.example.globalminusone.data.customcard

internal object BuiltInCustomCardTemplates {
    data class Template(
        val id: String,
        val fileName: String,
        val title: String,
        val summary: String,
        val rawContent: String
    )

    val declarative: List<Template> = listOf(
        Template(
            id = "sample.device.pulse",
            fileName = "device_pulse.gmocard.json",
            title = "设备状态速览",
            summary = "展示电量、内存与存储占用，点击展开网速与前台应用",
            rawContent = """
                {
                  "manifest": {
                    "schemaVersion": 1,
                    "id": "sample.device.pulse",
                    "name": "设备状态速览",
                    "version": "1.0.0",
                    "author": "GlobalMinusOne",
                    "description": "实时显示电量、内存与存储状态，支持展开查看网速和当前应用",
                    "runtime": "DECLARATIVE",
                    "entry": "card.json",
                    "defaultW": 32,
                    "defaultH": 12,
                    "minRefreshSec": 5,
                    "permissions": ["system.metrics"]
                  },
                  "spec": {
                    "refreshSec": 5,
                    "body": [
                      {
                        "type": "row",
                        "children": [
                          {"type": "metric", "label": "电量", "value": "{{host.battery}}%", "tone": "accent"},
                          {"type": "metric", "label": "内存", "value": "{{host.ramPercent}}%"},
                          {"type": "metric", "label": "存储", "value": "{{host.romPercent}}%"}
                        ]
                      },
                      {"type": "progress", "label": "内存占用 {{host.ramUsedGb}}/{{host.ramTotalGb}} GB", "progress": "{{host.ramPercent}}"},
                      {
                        "type": "row",
                        "children": [
                          {"type": "badge", "text": "{{host.charging}}"},
                          {"type": "button", "label": "展开详情", "action": {"type": "expand_pod"}}
                        ]
                      }
                    ],
                    "expandedBody": [
                      {"type": "metric", "label": "下载速率", "value": "{{host.rxSpeed}}"},
                      {"type": "metric", "label": "上传速率", "value": "{{host.txSpeed}}"},
                      {"type": "metric", "label": "当前应用", "value": "{{host.activeApp}}"},
                      {"type": "metric", "label": "时间", "value": "{{host.date}} {{host.time}}"}
                    ]
                  }
                }
            """.trimIndent()
        ),
        Template(
            id = "sample.habit.counter",
            fileName = "habit_counter.gmocard.json",
            title = "轻量打卡计数",
            summary = "独立本地计数存储，支持 +1 / -1 / 归零 / 复制记录",
            rawContent = """
                {
                  "manifest": {
                    "schemaVersion": 1,
                    "id": "sample.habit.counter",
                    "name": "轻量打卡计数",
                    "version": "1.0.0",
                    "author": "GlobalMinusOne",
                    "description": "使用卡片私有键值存储记录每日饮水或专注次数",
                    "runtime": "DECLARATIVE",
                    "entry": "card.json",
                    "defaultW": 32,
                    "defaultH": 12,
                    "minRefreshSec": 0,
                    "permissions": ["storage", "clipboard.write"],
                    "propsSchema": [
                      {"key": "label", "label": "项目名称", "defaultValue": "今日喝水", "placeholder": "例如：番茄专注 / 喝水"},
                      {"key": "unit", "label": "单位", "defaultValue": "杯", "placeholder": "次 / 杯 / 组"}
                    ]
                  },
                  "spec": {
                    "body": [
                      {
                        "type": "row",
                        "children": [
                          {"type": "metric", "label": "{{props.label}}", "value": "{{storage.count}} {{props.unit}}", "tone": "accent"},
                          {"type": "badge", "text": "私有存储"}
                        ]
                      },
                      {
                        "type": "row",
                        "children": [
                          {"type": "button", "label": "+1", "tone": "accent", "action": {"type": "storage_inc", "key": "count", "delta": 1}},
                          {"type": "button", "label": "-1", "action": {"type": "storage_inc", "key": "count", "delta": -1}},
                          {"type": "button", "label": "归零", "action": {"type": "storage_set", "key": "count", "value": "0"}},
                          {"type": "button", "label": "复制", "action": {"type": "copy", "value": "{{props.label}}：{{storage.count}} {{props.unit}}"}}
                        ]
                      }
                    ]
                  }
                }
            """.trimIndent()
        ),
        Template(
            id = "sample.github.repo",
            fileName = "github_repo_probe.gmocard.json",
            title = "GitHub 仓库探针",
            summary = "受限域名白名单请求 api.github.com 实时读取 Star/Fork/Issue",
            rawContent = """
                {
                  "manifest": {
                    "schemaVersion": 1,
                    "id": "sample.github.repo",
                    "name": "GitHub 仓库探针",
                    "version": "1.0.0",
                    "author": "GlobalMinusOne",
                    "description": "通过受控 HTTPS 白名单获取仓库星标与开放 Issue",
                    "runtime": "DECLARATIVE",
                    "entry": "card.json",
                    "defaultW": 32,
                    "defaultH": 13,
                    "minRefreshSec": 300,
                    "permissions": ["network", "open.uri"],
                    "allowedDomains": ["api.github.com"],
                    "propsSchema": [
                      {"key": "repo", "label": "仓库路径 (owner/name)", "defaultValue": "misaka02/GlobalMinusOne", "placeholder": "owner/repo"}
                    ]
                  },
                  "spec": {
                    "refreshSec": 300,
                    "dataSource": {
                      "url": "https://api.github.com/repos/{{props.repo}}",
                      "headers": {"Accept": "application/vnd.github+json"}
                    },
                    "body": [
                      {
                        "type": "row",
                        "children": [
                          {"type": "text", "text": "{{data.full_name}}", "tone": "accent"},
                          {"type": "badge", "text": "{{data.language}}"}
                        ]
                      },
                      {
                        "type": "row",
                        "children": [
                          {"type": "metric", "label": "Stars", "value": "{{data.stargazers_count}}"},
                          {"type": "metric", "label": "Forks", "value": "{{data.forks_count}}"},
                          {"type": "metric", "label": "Issues", "value": "{{data.open_issues_count}}"}
                        ]
                      },
                      {
                        "type": "row",
                        "children": [
                          {"type": "button", "label": "刷新", "action": {"type": "refresh"}},
                          {"type": "button", "label": "打开仓库", "action": {"type": "open_uri", "url": "{{data.html_url}}"}}
                        ]
                      }
                    ]
                  }
                }
            """.trimIndent()
        )
    )

    val web: List<Template> = listOf(
        Template(
            id = "sample.web.pomodoro",
            fileName = "pomodoro.html",
            title = "番茄专注计时（HTML）",
            summary = "SVG 进度环专注计时，支持持久化今日完成次数与一键复制总结",
            rawContent = """
                <!doctype html>
                <html lang="zh-CN">
                <head>
                <meta charset="utf-8" />
                <meta name="viewport" content="width=device-width,initial-scale=1" />
                <title>番茄专注计时</title>
                <script type="application/gmo-manifest+json">
                {
                  "schemaVersion": 1,
                  "id": "sample.web.pomodoro",
                  "name": "番茄专注计时（HTML）",
                  "version": "1.0.0",
                  "author": "GlobalMinusOne",
                  "description": "SVG 进度环专注计时，持久化完成数并跟随面板主题色",
                  "runtime": "WEBVIEW",
                  "entry": "index.html",
                  "defaultW": 32,
                  "defaultH": 16,
                  "permissions": ["storage", "clipboard.write"]
                }
                </script>
                <style>
                  *{box-sizing:border-box}
                  body{padding:10px;display:flex;align-items:center;gap:12px;user-select:none}
                  .ring{width:74px;height:74px;flex-shrink:0}
                  .meta{flex:1;min-width:0}
                  .time{font-size:22px;font-weight:700;font-variant-numeric:tabular-nums;color:var(--gmo-fg)}
                  .sub{font-size:11px;color:var(--gmo-fg-muted);margin:2px 0 8px}
                  .row{display:flex;gap:6px;flex-wrap:wrap}
                  button{border:1px solid var(--gmo-border);background:var(--gmo-surface);color:var(--gmo-fg);border-radius:8px;padding:4px 9px;font-size:11px}
                  button.pri{background:var(--gmo-accent);color:#fff;border-color:transparent}
                </style>
                </head>
                <body>
                <svg class="ring" viewBox="0 0 80 80">
                  <circle cx="40" cy="40" r="33" fill="none" stroke="var(--gmo-border)" stroke-width="6"/>
                  <circle id="arc" cx="40" cy="40" r="33" fill="none" stroke="var(--gmo-accent)" stroke-width="6"
                    stroke-linecap="round" stroke-dasharray="207.3" stroke-dashoffset="0" transform="rotate(-90 40 40)"/>
                </svg>
                <div class="meta">
                  <div class="time" id="disp">25:00</div>
                  <div class="sub">已完成 <b id="done">0</b> 轮 · <span id="st">就绪</span></div>
                  <div class="row">
                    <button class="pri" id="toggle">开始</button>
                    <button id="reset">重置</button>
                    <button id="min15">15m</button>
                    <button id="copyBtn">复制</button>
                  </div>
                </div>
                <script>
                  let s={total:1500,left:1500,running:false,endAt:0,done:0}, timer=null, stateGen=0, saveChain=Promise.resolve();
                  const C=207.3, disp=document.getElementById('disp'), arc=document.getElementById('arc'),
                        doneEl=document.getElementById('done'), st=document.getElementById('st'), tgl=document.getElementById('toggle');
                  function stopTimer(){ if(timer){clearInterval(timer);timer=null;} }
                  function saveState(){
                    stateGen++;
                    const snap=JSON.stringify(s);
                    saveChain=saveChain.then(()=>GMO.storage.set('state', snap)).catch(()=>{});
                    return saveChain;
                  }
                  function currentLeft(){
                    return s.running && s.endAt>0 ? Math.max(0, Math.ceil((s.endAt-Date.now())/1000)) : s.left;
                  }
                  function draw(){
                    const l=currentLeft();
                    const m=String(Math.floor(l/60)).padStart(2,'0'), sec=String(l%60).padStart(2,'0');
                    disp.textContent=m+':'+sec;
                    arc.style.strokeDashoffset=String(C*(1-l/Math.max(1,s.total)));
                    doneEl.textContent=s.done; tgl.textContent=s.running?'暂停':'开始';
                    if(s.running && !timer) timer=setInterval(tick,500);
                    if(!s.running) stopTimer();
                  }
                  function tick(){
                    if(!s.running) return;
                    const l=currentLeft(); s.left=l;
                    if(l<=0){ s.running=false; s.endAt=0; s.left=0; s.done+=1; st.textContent='已完成一轮'; stopTimer(); saveState(); }
                    draw();
                  }
                  function loadState(){
                    const gen=stateGen;
                    GMO.storage.get('state').then(raw=>{
                      if(gen!==stateGen) return;
                      if(raw){
                        try{ s=Object.assign({total:1500,left:1500,running:false,endAt:0,done:0}, JSON.parse(raw)); }catch(_){}
                      }
                      if(s.running && s.endAt>0 && Date.now()>=s.endAt){
                        s.running=false; s.endAt=0; s.left=0; s.done+=1; st.textContent='已完成一轮'; saveState();
                      } else {
                        st.textContent=s.running?'专注中':'就绪';
                      }
                      draw();
                    }).catch(draw);
                  }
                  tgl.onclick=()=>{
                    if(s.running){ s.left=currentLeft(); s.running=false; s.endAt=0; st.textContent='已暂停'; }
                    else{ if(s.left<=0)s.left=s.total; s.running=true; s.endAt=Date.now()+s.left*1000; st.textContent='专注中'; }
                    saveState(); draw();
                  };
                  document.getElementById('reset').onclick=()=>{ s.running=false; s.endAt=0; s.total=1500; s.left=1500; st.textContent='就绪'; saveState(); draw(); };
                  document.getElementById('min15').onclick=()=>{ s.running=false; s.endAt=0; s.total=900; s.left=900; st.textContent='15分钟'; saveState(); draw(); };
                  document.getElementById('copyBtn').onclick=()=>GMO.copy('番茄专注已完成 '+s.done+' 轮');
                  loadState();
                  window.addEventListener('gmo:visibilitychange', e=>{ if(e.detail.visible) loadState(); else stopTimer(); });
                </script>
                </body>
                </html>
            """.trimIndent()
        ),
        Template(
            id = "sample.web.converter",
            fileName = "unit_converter.html",
            title = "随手换算工具（HTML）",
            summary = "支持长度/温度/数据单位/HEX↔RGB 互转，展开大窗支持输入法",
            rawContent = """
                <!doctype html>
                <html lang="zh-CN">
                <head>
                <meta charset="utf-8" />
                <meta name="viewport" content="width=device-width,initial-scale=1" />
                <title>随手换算工具</title>
                <script type="application/gmo-manifest+json">
                {
                  "schemaVersion": 1,
                  "id": "sample.web.converter",
                  "name": "随手换算工具（HTML）",
                  "version": "1.0.0",
                  "author": "GlobalMinusOne",
                  "description": "长度/温度/存储/HEX颜色互转，点击右上角展开浮舱可使用系统键盘输入",
                  "runtime": "WEBVIEW",
                  "entry": "index.html",
                  "defaultW": 32,
                  "defaultH": 16,
                  "permissions": ["clipboard.write", "stash.write"]
                }
                </script>
                <style>
                  *{box-sizing:border-box}
                  body{padding:10px;display:flex;flex-direction:column;gap:8px;color:var(--gmo-fg)}
                  .row{display:flex;gap:6px;align-items:center}
                  select,input{flex:1;min-width:0;border:1px solid var(--gmo-border);background:var(--gmo-surface);color:var(--gmo-fg);border-radius:8px;padding:6px 8px;font-size:12px}
                  .out{font-size:14px;font-weight:700;font-variant-numeric:tabular-nums;color:var(--gmo-accent);min-height:20px}
                  button{border:1px solid var(--gmo-border);background:var(--gmo-surface);color:var(--gmo-fg);border-radius:8px;padding:5px 10px;font-size:11px}
                </style>
                </head>
                <body>
                <div class="row">
                  <select id="mode">
                    <option value="len">km ↔ mi</option>
                    <option value="temp">°C ↔ °F</option>
                    <option value="data">MB ↔ GB</option>
                    <option value="hex">HEX → RGB</option>
                  </select>
                  <button onclick="GMO.expandPod()">展开输入</button>
                </div>
                <input id="inp" placeholder="输入数值或 #2196F3" value="10" />
                <div class="out" id="res">10 km = 6.214 mi</div>
                <div class="row">
                  <button onclick="GMO.copy(res.textContent)">复制结果</button>
                  <button onclick="GMO.stash(res.textContent)">存中转站</button>
                </div>
                <script>
                  const mode=document.getElementById('mode'), inp=document.getElementById('inp'), res=document.getElementById('res');
                  function calc(){
                    const m=mode.value, raw=inp.value.trim(), n=parseFloat(raw);
                    if(m==='hex'){
                      const c=raw.replace('#','');
                      if(/^[0-9a-f]{6}$/i.test(c)){
                        const r=parseInt(c.slice(0,2),16), g=parseInt(c.slice(2,4),16), b=parseInt(c.slice(4,6),16);
                        res.textContent='#'+c.toUpperCase()+' = rgb('+r+', '+g+', '+b+')';
                      } else res.textContent='请输入 6 位 HEX（如 #2196F3）';
                      return;
                    }
                    if(Number.isNaN(n)){ res.textContent='请输入有效数字'; return; }
                    if(m==='len') res.textContent=n+' km = '+(n*0.621371).toFixed(3)+' mi';
                    if(m==='temp') res.textContent=n+' °C = '+((n*9/5)+32).toFixed(1)+' °F';
                    if(m==='data') res.textContent=n+' MB = '+(n/1024).toFixed(3)+' GB';
                  }
                  mode.onchange=calc; inp.oninput=calc; calc();
                </script>
                </body>
                </html>
            """.trimIndent()
        )
    )

    val all: List<Template> = declarative + web
    val extendedAll: List<Template> = declarative + BuiltInRichCardTemplates.declarative + web
}
