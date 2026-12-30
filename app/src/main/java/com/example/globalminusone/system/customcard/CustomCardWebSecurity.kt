package com.example.globalminusone.system.customcard

import com.example.globalminusone.core.async.runCatchingCancellable
import com.example.globalminusone.data.customcard.CustomCardManifestValidator
import java.net.URI
import java.util.Locale
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal data class WebCardThemeTokens(
    val bgHex: String,
    val surfaceHex: String,
    val fgHex: String,
    val fgMutedHex: String,
    val accentHex: String,
    val borderHex: String,
    val radiusDp: Int,
    val isDark: Boolean
) {
    fun toJsonObject(): JsonObject = buildJsonObject {
        put("bg", bgHex)
        put("surface", surfaceHex)
        put("fg", fgHex)
        put("fgMuted", fgMutedHex)
        put("accent", accentHex)
        put("border", borderHex)
        put("radiusDp", radiusDp)
        put("isDark", isDark)
    }
}

internal object CustomCardWebSecurity {
    const val VIRTUAL_HOST = "card.gmo.local"
    const val MAX_BRIDGE_PAYLOAD_BYTES = 64 * 1024
    private val HEAD_OPEN_REGEX = Regex("<head\\b[^>]*>", RegexOption.IGNORE_CASE)
    private val HEAD_CLOSE_REGEX = Regex("</head>", RegexOption.IGNORE_CASE)

    fun cardBaseUrl(cardId: String, entry: String): String =
        "https://$VIRTUAL_HOST/cards/$cardId/${entry.trim().trimStart('/')}"

    fun isAllowedCardDocumentUrl(url: String?, cardId: String): Boolean {
        if (url.isNullOrBlank() || !CustomCardManifestValidator.ID_REGEX.matches(cardId)) return false
        val uri = runCatchingCancellable { URI(url.trim()) }.getOrNull() ?: return false
        val host = uri.host?.lowercase(Locale.ROOT) ?: return false
        val validOrigin = uri.scheme.equals("https", ignoreCase = true) &&
            host == VIRTUAL_HOST &&
            uri.rawUserInfo == null &&
            (uri.port == -1 || uri.port == 443)
        if (!validOrigin) return false
        val rawPath = uri.rawPath ?: return false
        val rawLower = rawPath.lowercase(Locale.ROOT)
        val hasTraversal = rawPath.contains('\\') ||
            rawPath.contains("..") ||
            rawLower.contains("%2e") ||
            listOf("%2f", "%5c").any { rawLower.contains(it) }
        if (hasTraversal) return false
        val prefix = "/cards/$cardId/"
        return uri.path?.startsWith(prefix) == true
    }

    fun extractRelativeAssetPath(url: String?, cardId: String): String? {
        if (!isAllowedCardDocumentUrl(url, cardId)) return null
        val path = runCatchingCancellable { URI(url!!.trim()).path }.getOrNull() ?: return null
        val rel = path.removePrefix("/cards/$cardId/")
        if (rel.isEmpty() || rel.endsWith('/') || rel.contains("..")) return null
        val lower = rel.lowercase(Locale.ROOT)
        if (lower in CustomCardManifestValidator.RESERVED_STORE_FILES || lower.endsWith(".tmp")) return null
        val validSegments = rel.split('/').all { seg -> seg.isNotEmpty() && seg != "." && seg != ".." }
        return if (validSegments) rel else null
    }

    fun buildCspHeader(): String =
        "default-src 'self' https://$VIRTUAL_HOST; " +
            "script-src 'self' 'unsafe-inline'; " +
            "style-src 'self' 'unsafe-inline'; " +
            "img-src 'self' data: blob:; " +
            "font-src 'self' data:; " +
            "media-src 'self' blob:; " +
            "connect-src 'none'; " +
            "frame-src 'none'; " +
            "child-src 'none'; " +
            "object-src 'none'; " +
            "base-uri 'none'; " +
            "form-action 'none';"

    fun guessMimeType(relativePath: String): String {
        val ext = relativePath.substringAfterLast('.', "").lowercase(Locale.ROOT)
        return when (ext) {
            "html", "htm" -> "text/html"
            "js", "mjs" -> "application/javascript"
            "css" -> "text/css"
            "json" -> "application/json"
            "svg" -> "image/svg+xml"
            "png" -> "image/png"
            "jpg", "jpeg" -> "image/jpeg"
            "webp" -> "image/webp"
            "gif" -> "image/gif"
            "woff2" -> "font/woff2"
            "woff" -> "font/woff"
            else -> "text/plain"
        }
    }

    fun quoteJsString(value: String): String {
        val sb = StringBuilder(value.length + 8)
        sb.append('"')
        for (ch in value) {
            when (ch) {
                '\\' -> sb.append("\\\\")
                '"' -> sb.append("\\\"")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                '<' -> sb.append("\\u003C")
                '>' -> sb.append("\\u003E")
                '&' -> sb.append("\\u0026")
                '\u2028' -> sb.append("\\u2028")
                '\u2029' -> sb.append("\\u2029")
                else -> if (ch.code < 0x20) {
                    sb.append("\\u%04x".format(Locale.ROOT, ch.code))
                } else {
                    sb.append(ch)
                }
            }
        }
        sb.append('"')
        return sb.toString()
    }

    fun buildThemeCssScript(theme: WebCardThemeTokens): String {
        val themeJson = Json.encodeToString(JsonObject.serializer(), theme.toJsonObject())
        return """
            (function(){
              var t=$themeJson;
              var r=document.documentElement;
              if(!r)return;
              r.style.setProperty('--gmo-bg',t.bg);
              r.style.setProperty('--gmo-surface',t.surface);
              r.style.setProperty('--gmo-fg',t.fg);
              r.style.setProperty('--gmo-fg-muted',t.fgMuted);
              r.style.setProperty('--gmo-accent',t.accent);
              r.style.setProperty('--gmo-border',t.border);
              r.style.setProperty('--gmo-radius',t.radiusDp+'px');
              r.style.colorScheme=t.isDark?'dark':'light';
              r.dataset.gmoTheme=t.isDark?'dark':'light';
              if(window.__gmoThemeListeners){
                window.__gmoThemeListeners.forEach(function(fn){try{fn(t);}catch(_){}});
              }
              window.dispatchEvent(new CustomEvent('gmo:themechange',{detail:t}));
            })();
        """.trimIndent()
    }

    private val GMO_SDK_PRELUDE_JS = """
              if(window.GMO)return;
              var seq=0, pending=new Map(), listeners=[];
              window.__gmoThemeListeners=listeners;
              function diag(msg){
                try{if(window._gmoNative&&window._gmoNative.reportDiagnostic)window._gmoNative.reportDiagnostic(String(msg||''));}catch(_){}
              }
              function call(method,payload){
                var id=++seq;
                return new Promise(function(resolve,reject){
                  pending.set(id,{resolve:resolve,reject:reject});
                  try{
                    window._gmoNative.invoke(String(id),String(method),JSON.stringify(payload||{}));
                  }catch(e){
                    pending.delete(id);
                    reject(e);
                  }
                });
              }
              function wrapHttp(res){
                var raw=res&&typeof res.text==='string'?res.text:'';
                return {
                  ok:Boolean(res&&res.ok),
                  status:Number(res&&res.status||0),
                  text:raw,
                  body:raw,
                  json:function(){
                    try{return Promise.resolve(JSON.parse(raw));}
                    catch(err){diag('JSON 解析失败: '+(err&&err.message?err.message:err));return Promise.reject(err);}
                  }
                };
              }
              function installMemStorage(prop){
                try{ if(window[prop])return; }catch(_){}
                var mem=Object.create(null);
                var shim={
                  getItem:function(k){k=String(k);return Object.prototype.hasOwnProperty.call(mem,k)?mem[k]:null;},
                  setItem:function(k,v){mem[String(k)]=String(v);},
                  removeItem:function(k){delete mem[String(k)];},
                  clear:function(){mem=Object.create(null);},
                  key:function(i){return Object.keys(mem)[i]||null;},
                  get length(){return Object.keys(mem).length;}
                };
                try{Object.defineProperty(window,prop,{value:shim,configurable:true});}catch(_){}
              }
              installMemStorage('localStorage');
              installMemStorage('sessionStorage');
              window.addEventListener('error',function(e){diag('JS Error: '+(e&&e.message?e.message:'script error'));});
              window.addEventListener('unhandledrejection',function(e){
                var r=e&&e.reason;
                diag('Promise 未捕获: '+(r&&r.message?r.message:String(r||'error')));
              });
              window.fetch=function(u){
                var msg='安全沙箱禁止原生 fetch('+(u||'')+')，请改用 await GMO.fetch(url) 并在 allowedDomains 声明域名';
                diag(msg);
                return Promise.reject(new Error(msg));
              };
              window.__gmoResolve=function(id,ok,resJson,errMsg){
                var entry=pending.get(id);
                if(!entry)return;
                pending.delete(id);
                if(ok){ try{entry.resolve(JSON.parse(resJson));}catch(_){entry.resolve(resJson);} }
                else{ entry.reject(new Error(errMsg||'GMO bridge error')); }
              };
    """.trimIndent()

    private val GMO_SDK_API_JS = """
              window.GMO={
                capabilities:function(){return call('capabilities',{});},
                getProps:function(){return call('getProps',{});},
                getTheme:function(){return call('getTheme',{});},
                metrics:function(){return call('metrics',{});},
                storage:{
                  get:function(k){return call('storage.get',k==null?{}:{key:String(k)});},
                  set:function(k,v){return call('storage.set',{key:String(k),value:v==null?'':String(v)});},
                  remove:function(k){return call('storage.remove',{key:String(k)});},
                  clear:function(){return call('storage.clear',{});}
                },
                fetch:function(url,opts){
                  var o=opts||{};
                  return call('fetch',{
                    url:String(url),
                    method:o.method?String(o.method):'GET',
                    headers:o.headers||{},
                    body:o.body==null?'':(typeof o.body==='string'?o.body:JSON.stringify(o.body)),
                    timeoutSec:o.timeoutSec||8
                  }).then(wrapHttp);
                },
                fetchJson:function(url,opts){return window.GMO.fetch(url,opts).then(function(r){return r.json();});},
                copy:function(text){return call('copy',{text:String(text==null?'':text)});},
                readClipboard:function(){return call('readClipboard',{});},
                clipboardHistory:function(limit){return call('clipboardHistory',{limit:limit||20});},
                stash:function(text){return call('stash',{text:String(text==null?'':text)});},
                stashList:function(limit){return call('stashList',{limit:limit||20});},
                notes:{
                  get:function(){return call('notes.get',{});},
                  set:function(text){return call('notes.set',{text:String(text==null?'':text)});}
                },
                todos:{
                  list:function(){return call('todos.list',{});},
                  add:function(text){return call('todos.add',{text:String(text==null?'':text)});},
                  toggle:function(id){return call('todos.toggle',{id:String(id==null?'':id)});},
                  delete:function(id){return call('todos.delete',{id:String(id==null?'':id)});}
                },
                apps:{
                  list:function(query,limit){return call('apps.list',{query:query?String(query):'',limit:limit||60});},
                  launch:function(pkg){return call('apps.launch',{packageName:String(pkg==null?'':pkg)});}
                },
                usage:{today:function(limit){return call('usage.today',{limit:limit||10});}},
                media:{
                  status:function(){return call('media.status',{});},
                  track:function(){return call('media.track',{});},
                  command:function(cmd){return call('media.command',{command:String(cmd==null?'':cmd)});}
                },
                panel:{
                  openAi:function(prompt){return call('panel.openAi',{prompt:String(prompt==null?'':prompt)});},
                  openPage:function(target){return call('panel.openPage',{target:String(target==null?'':target)});}
                },
                openUri:function(url){return call('openUri',{url:String(url==null?'':url)});},
                toast:function(msg){return call('toast',{message:String(msg==null?'':msg)});},
                haptic:function(){return call('haptic',{});},
                expandPod:function(){return call('expandPod',{});},
                onThemeChange:function(fn){if(typeof fn==='function')listeners.push(fn);}
              };
    """.trimIndent()

    fun buildGmoSdkInitScript(theme: WebCardThemeTokens): String {
        val themeApply = buildThemeCssScript(theme)
        return "(function(){\n$GMO_SDK_PRELUDE_JS\n$GMO_SDK_API_JS\n$themeApply\n})();"
    }

    fun injectBootstrapIntoHtml(rawHtml: String, theme: WebCardThemeTokens): String {
        val sdkScript = buildGmoSdkInitScript(theme)
        val snippet = "<style>html,body{margin:0;padding:0;background:transparent;" +
            "color:var(--gmo-fg,#1f2329);font-family:system-ui,-apple-system,sans-serif;}</style>" +
            "<script>$sdkScript</script>"
        val insertIdx = findHeadInsertionIndex(rawHtml).coerceIn(0, rawHtml.length)
        return rawHtml.substring(0, insertIdx) + snippet + rawHtml.substring(insertIdx)
    }

    internal fun findHeadInsertionIndex(rawHtml: String): Int {
        var pos = 0
        val len = rawHtml.length
        while (pos < len) {
            if (rawHtml.startsWith("<!--", pos)) {
                val endComment = rawHtml.indexOf("-->", pos + 4)
                pos = if (endComment >= 0) endComment + 3 else return 0
                continue
            }
            val nextComment = rawHtml.indexOf("<!--", pos).let { if (it >= 0) it else len }
            val chunk = rawHtml.substring(pos, nextComment)
            val openMatch = HEAD_OPEN_REGEX.find(chunk)
            if (openMatch != null) return pos + openMatch.range.last + 1
            val closeMatch = HEAD_CLOSE_REGEX.find(chunk)
            if (closeMatch != null) return pos + closeMatch.range.first
            pos = nextComment
        }
        return 0
    }
}
