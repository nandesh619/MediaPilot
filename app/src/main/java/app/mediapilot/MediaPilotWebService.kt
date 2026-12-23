package app.mediapilot

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import io.ktor.server.application.*
import io.ktor.server.engine.embeddedServer
import io.ktor.server.engine.ApplicationEngine
import io.ktor.server.cio.CIO
import io.ktor.server.response.*
import io.ktor.server.request.*
import io.ktor.server.routing.*
import io.ktor.http.*
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

class MediaPilotWebService : Service() {
    private var server: ApplicationEngine? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            server?.stop(500, 1000)
            server = null
            getSharedPreferences("mediapilot", MODE_PRIVATE).edit().putBoolean(RUNNING_PREF, false).apply()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        startForeground(NOTIFICATION_ID, buildNotification())
        if (server == null) {
            server = embeddedServer(CIO, host = "0.0.0.0", port = PORT) {
                routing {
                    get("/") { call.respondText(WEB_PAGE, ContentType.Text.Html) }
                    get("/api/status") {
                        if (!authorized(call.request.headers["X-MediaPilot-Token"])) {
                            call.respond(HttpStatusCode.Unauthorized, "Unauthorized")
                        } else {
                            call.respondText(
                                JSONObject().put("service", "MediaPilot Web").put("status", "running").toString(),
                                ContentType.Application.Json
                            )
                        }
                    }
                    get("/api/search") {
                        if (!requireAuthorization(call)) return@get
                        val query = call.request.queryParameters["q"].orEmpty().trim()
                        val type = call.request.queryParameters["type"].orEmpty()
                        if (query.isBlank() || type !in listOf("movie", "tv")) {
                            call.respond(HttpStatusCode.BadRequest, "Provide q and type=movie or tv")
                            return@get
                        }
                        proxyTmdb(call, "/search/$type", mapOf("query" to query, "include_adult" to (call.request.queryParameters["include_adult"] == "true").toString()))
                    }
                    get("/api/trending") {
                        if (!requireAuthorization(call)) return@get
                        val type = call.request.queryParameters["type"].orEmpty().ifBlank { "movie" }
                        if (type !in listOf("movie", "tv")) {
                            call.respond(HttpStatusCode.BadRequest, "type must be movie or tv")
                            return@get
                        }
                        proxyTmdb(call, "/trending/$type/week", emptyMap())
                    }
                    get("/api/details") {
                        if (!requireAuthorization(call)) return@get
                        val type = call.request.queryParameters["type"].orEmpty()
                        val id = call.request.queryParameters["id"]?.toIntOrNull()
                        if (type !in listOf("movie", "tv") || id == null || id <= 0) {
                            call.respond(HttpStatusCode.BadRequest, "Provide a valid type and id")
                            return@get
                        }
                        proxyTmdb(call, "/$type/$id", mapOf("append_to_response" to "credits,videos,watch/providers"))
                    }
                    get("/api/recommendations") {
                        if (!requireAuthorization(call)) return@get
                        val type = call.request.queryParameters["type"].orEmpty()
                        val id = call.request.queryParameters["id"]?.toIntOrNull()
                        if (type !in listOf("movie", "tv") || id == null || id <= 0) {
                            call.respond(HttpStatusCode.BadRequest, "Provide a valid type and id")
                            return@get
                        }
                        proxyTmdb(call, "/$type/$id/recommendations", emptyMap())
                    }
                }
            }.start(wait = false)
            getSharedPreferences("mediapilot", MODE_PRIVATE).edit().putBoolean(RUNNING_PREF, true).apply()
        }
        return START_STICKY
    }

    private suspend fun requireAuthorization(call: ApplicationCall): Boolean {
        if (authorized(call.request.headers["X-MediaPilot-Token"])) return true
        call.respond(HttpStatusCode.Unauthorized, "Unauthorized")
        return false
    }

    private suspend fun proxyTmdb(call: ApplicationCall, path: String, parameters: Map<String, String>) {
        val apiKey = getSharedPreferences("mediapilot", MODE_PRIVATE)
            .getString("tmdb_api_key", "").orEmpty()
        if (apiKey.isBlank()) {
            call.respond(HttpStatusCode.PreconditionFailed, "Add your TMDB API key in MediaPilot Settings")
            return
        }
        try {
            val query = (parameters + ("api_key" to apiKey)).entries.joinToString("&") {
                "${URLEncoder.encode(it.key, "UTF-8")}=${URLEncoder.encode(it.value, "UTF-8")}"
            }
            val connection = (URL("https://api.themoviedb.org/3$path?$query").openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 12000
                readTimeout = 15000
            }
            try {
                val code = connection.responseCode
                val stream = if (code in 200..299) connection.inputStream else connection.errorStream
                val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
                if (code !in 200..299) {
                    val message = runCatching { JSONObject(body).optString("status_message") }.getOrNull()
                    call.respond(HttpStatusCode.BadGateway, message?.takeIf { it.isNotBlank() } ?: "TMDB request failed (HTTP $code)")
                } else {
                    call.respondText(body, ContentType.Application.Json)
                }
            } finally {
                connection.disconnect()
            }
        } catch (error: Exception) {
            call.respond(HttpStatusCode.BadGateway, error.message ?: "TMDB request failed")
        }
    }

    private fun authorized(supplied: String?): Boolean {
        val expected = getSharedPreferences("mediapilot", MODE_PRIVATE)
            .getString(TOKEN_PREF, null) ?: return false
        return supplied != null && supplied == expected
    }

    private fun buildNotification(): Notification =
        NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle("MediaPilot Web is running")
            .setContentText("Discovery and media management available on port $PORT")
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .build()

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(CHANNEL_ID, "MediaPilot Web", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    override fun onDestroy() {
        server?.stop(500, 1000)
        server = null
        getSharedPreferences("mediapilot", MODE_PRIVATE).edit().putBoolean(RUNNING_PREF, false).apply()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val PORT = 8787
        const val TOKEN_PREF = "web_access_token"
        const val RUNNING_PREF = "web_running"
        const val ACTION_STOP = "app.mediapilot.action.STOP_WEB"
        private const val CHANNEL_ID = "mediapilot_web"
        private const val NOTIFICATION_ID = 8787

        private val WEB_PAGE = """
<!doctype html>
<html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<meta name="theme-color" content="#10151f"><title>MediaPilot</title>
<style>
:root{color-scheme:dark;--bg:#10151f;--panel:#1b2535;--muted:#aab7c9;--accent:#c8f29b;--line:#334258}
*{box-sizing:border-box}body{margin:0;background:var(--bg);color:#f4f6fa;font:15px system-ui,-apple-system,sans-serif}
header{position:sticky;top:0;z-index:5;background:#10151fee;backdrop-filter:blur(16px);border-bottom:1px solid var(--line);padding:16px max(18px,calc((100vw - 1180px)/2))}
.brand{font-size:22px;font-weight:750;letter-spacing:-.5px}.brand span{color:var(--accent)}
nav{display:flex;gap:8px;overflow:auto;margin-top:14px}nav button,.chip{background:transparent;color:var(--muted);border:1px solid var(--line);border-radius:999px;padding:9px 15px;white-space:nowrap}
nav button.active,.primary{background:var(--accent);color:#152033;border-color:var(--accent)}
main{max-width:1180px;margin:auto;padding:24px 18px 60px}.hero{padding:22px;border-radius:20px;background:linear-gradient(120deg,#243b56,#20283b 65%,#29334a);margin-bottom:26px}
h1{font-size:clamp(27px,5vw,42px);margin:0 0 8px;letter-spacing:-1px}.muted{color:var(--muted)}.search{display:flex;gap:9px;margin-top:18px;flex-wrap:wrap}.search #q{order:1;flex:1;min-width:180px}.search #type{order:2;min-width:125px}.search .primary{order:3}.filter-row{display:flex;align-items:center;gap:9px;margin-top:12px;color:var(--muted);font-size:14px}.filter-row input{min-width:auto;accent-color:var(--accent)}
input,select{background:#111a28;border:1px solid var(--line);color:white;border-radius:11px;padding:12px;font:inherit;min-width:0}
#q{flex:1;min-width:180px}button{cursor:pointer;font:inherit;border-radius:11px;padding:11px 15px;border:1px solid var(--line);background:var(--panel);color:white}
button:disabled{opacity:.5;cursor:wait}.section-head{display:flex;align-items:end;justify-content:space-between;margin:28px 0 14px;gap:12px}
h2{font-size:21px;margin:0}.grid{display:grid;grid-template-columns:repeat(auto-fill,minmax(145px,1fr));gap:16px}
.poster{border:0;background:none;padding:0;text-align:left;min-width:0}.poster img{display:block;width:100%;aspect-ratio:2/3;object-fit:cover;border-radius:13px;background:#263449}
.poster .name{display:block;font-weight:650;margin-top:8px;line-height:1.25}.poster .meta{display:block;color:var(--muted);font-size:13px;margin-top:4px}
#status{min-height:24px;color:var(--muted);margin:12px 0}.token{display:flex;gap:8px;flex-wrap:wrap;margin:16px 0}.token input{flex:1;min-width:220px}
.detail{display:grid;grid-template-columns:minmax(150px,260px) 1fr;gap:24px;background:var(--panel);padding:20px;border-radius:18px}
.detail img{width:100%;border-radius:12px}.detail h2{font-size:30px;margin:4px 0 10px}.detail p{line-height:1.55}
.backdrop{width:100%;max-height:390px;object-fit:cover;border-radius:16px;margin-bottom:18px}.subsection{margin:24px 0}.subsection h3{margin:0 0 12px;font-size:19px}.people{display:grid;grid-template-columns:repeat(auto-fill,minmax(105px,1fr));gap:12px}.person{background:var(--panel);border-radius:12px;overflow:hidden}.person img{width:100%;aspect-ratio:2/3;object-fit:cover}.person div{padding:8px;font-size:13px}.person b{display:block}.season{padding:12px;background:var(--panel);border-radius:12px}.season b{display:block}.trailer{display:inline-block;color:var(--accent);padding:10px 0}
.pills{display:flex;flex-wrap:wrap;gap:7px;margin:12px 0}.pill{border:1px solid var(--line);padding:5px 9px;border-radius:999px;color:var(--muted);font-size:12px}
.hidden{display:none!important}.empty{padding:25px;border:1px dashed var(--line);border-radius:14px;color:var(--muted)}
@media(max-width:620px){.detail{grid-template-columns:110px 1fr;padding:13px;gap:13px}.detail h2{font-size:22px}.grid{grid-template-columns:repeat(3,minmax(0,1fr));gap:11px}}
</style></head><body>
<header><div class="brand">Media<span>Pilot</span></div><nav>
<button class="active" data-view="discover">Discover</button><button data-view="movies">Movies</button><button data-view="tv">TV Shows</button><button data-view="search">Search</button>
</nav></header>
<main>
<section class="hero"><h1>Find your next favourite.</h1><div class="muted">Discover movies and series, explore details and get recommendations.</div>
<form class="search" id="search"><input id="q" placeholder="Search movies and TV shows…" required><select id="type"><option value="movie">Movies</option><option value="tv">TV shows</option></select><button class="primary">Search</button></form><label class="filter-row"><input id="nsfw" type="checkbox"> Include adult / NSFW results</label></section>
<div class="token" id="connectionPanel"><input id="token" type="password" autocomplete="off" placeholder="MediaPilot access token"><button id="saveToken">Connect</button></div>
<div id="status" role="status">Enter your access token to connect.</div>
<section id="home"><div class="section-head"><h2>Trending movies</h2></div><div id="trendingMovies" class="grid"></div><div class="section-head"><h2>Trending TV</h2></div><div id="trendingTv" class="grid"></div></section>
<section id="resultsSection" class="hidden"><div class="section-head"><h2 id="resultsTitle">Search results</h2></div><div id="results" class="grid"></div></section>
<section id="detailSection" class="hidden"></section>
</main>
<script>
const $=s=>document.querySelector(s),token=$('#token'),status=$('#status');let currentView='discover';
token.value=localStorage.getItem('mediapilot_token')||'';$('#nsfw').checked=localStorage.getItem('mediapilot_nsfw')==='true';
function api(path){const sep=path.includes('?')?'&':'?';path+=sep+'include_adult='+($('#nsfw').checked?'true':'false');return fetch(path,{headers:{'X-MediaPilot-Token':token.value.trim()}}).then(async r=>{if(!r.ok)throw Error(r.status===401?'Invalid access token':await r.text());return r.json()})}
function titleName(x,type){return x.title||x.name||(type==='movie'?'Untitled movie':'Untitled show')}
function posterCard(x,type){const b=document.createElement('button');b.className='poster';const img=document.createElement('img');img.loading='lazy';img.alt='';img.src=x.poster_path?'https://image.tmdb.org/t/p/w500'+x.poster_path:(x.poster||'');const name=document.createElement('span');name.className='name';name.textContent=titleName(x,type);const meta=document.createElement('span');meta.className='meta';const date=x.release_date||x.first_air_date||x.year||'';meta.textContent=[date.slice(0,4),x.vote_average?'★ '+Number(x.vote_average).toFixed(1):''].filter(Boolean).join(' · ');b.append(img,name,meta);b.addEventListener('click',()=>showDetails(x.id,type));return b}
function renderGrid(node,items,type){node.replaceChildren();items=items.filter(x=>$('#nsfw').checked||!x.adult);if(!items.length){node.innerHTML='<div class="empty">No titles found.</div>';return}items.forEach(x=>node.append(posterCard(x,type)))}
async function loadTrending(type,node){try{const data=await api('/api/trending?type='+type);renderGrid(node,data.results||[],type)}catch(e){status.textContent=e.message}}
async function connect(){localStorage.setItem('mediapilot_token',token.value.trim());try{await api('/api/status');$('#connectionPanel').classList.add('hidden');status.textContent='Connected to MediaPilot';await Promise.all([loadTrending('movie',$('#trendingMovies')),loadTrending('tv',$('#trendingTv'))])}catch(e){$('#connectionPanel').classList.remove('hidden');status.textContent=e.message}}
$('#saveToken').addEventListener('click',connect);$('#nsfw').addEventListener('change',()=>{localStorage.setItem('mediapilot_nsfw',$('#nsfw').checked?'true':'false');if(currentView==='discover'||currentView==='movies'||currentView==='tv')connect()});if(token.value)connect();
document.querySelectorAll('nav button').forEach(b=>b.addEventListener('click',()=>{document.querySelectorAll('nav button').forEach(x=>x.classList.toggle('active',x===b));currentView=b.dataset.view;$('#detailSection').classList.add('hidden');$('#resultsSection').classList.add('hidden');$('#home').classList.toggle('hidden',currentView==='search');if(currentView==='movies')loadTrending('movie',$('#trendingMovies'));if(currentView==='tv')loadTrending('tv',$('#trendingTv'));if(currentView==='search'){$('#home').classList.add('hidden');$('#resultsSection').classList.remove('hidden');$('#resultsTitle').textContent='Search for a title'}}));
$('#search').addEventListener('submit',async e=>{e.preventDefault();const q=$('#q').value.trim(),type=$('#type').value;if(!q)return;$('#home').classList.add('hidden');$('#detailSection').classList.add('hidden');$('#resultsSection').classList.remove('hidden');$('#resultsTitle').textContent='Results for “'+q+'”';status.textContent='Searching…';try{const data=await api('/api/search?q='+encodeURIComponent(q)+'&type='+type);renderGrid($('#results'),data.results||[],type);status.textContent=(data.results||[]).length+' results'}catch(err){status.textContent=err.message}});
async function showDetails(id,type){
 status.textContent='Loading title details…';$('#home').classList.add('hidden');$('#resultsSection').classList.add('hidden');
 const section=$('#detailSection');section.classList.remove('hidden');section.replaceChildren();
 try{
  const d=await api('/api/details?type='+type+'&id='+id);
  const addSection=(title)=>{const s=document.createElement('section');s.className='subsection';const h=document.createElement('h3');h.textContent=title;s.append(h);section.append(s);return s};
  if(d.backdrop_path){const bg=document.createElement('img');bg.className='backdrop';bg.src='https://image.tmdb.org/t/p/w1280'+d.backdrop_path;bg.alt='';section.append(bg)}
  const wrap=document.createElement('div');wrap.className='detail';
  const img=document.createElement('img');img.src=d.poster_path?'https://image.tmdb.org/t/p/w500'+d.poster_path:'';img.alt=titleName(d,type);
  const info=document.createElement('div');const h=document.createElement('h2');h.textContent=titleName(d,type);
  const meta=document.createElement('div');meta.className='pills';
  const runtime=type==='movie'?(d.runtime?d.runtime+' min':''):(d.number_of_seasons?d.number_of_seasons+' seasons':'');
  [d.release_date||d.first_air_date,d.vote_average?'★ '+Number(d.vote_average).toFixed(1)+'/10':'',d.original_language?.toUpperCase(),runtime,d.status].filter(Boolean).forEach(v=>{const p=document.createElement('span');p.className='pill';p.textContent=v;meta.append(p)});
  const genres=document.createElement('div');genres.className='pills';(d.genres||[]).forEach(g=>{const p=document.createElement('span');p.className='pill';p.textContent=g.name;genres.append(p)});
  const overview=document.createElement('p');overview.textContent=d.overview||'No overview available.';
  const back=document.createElement('button');back.textContent='← Back to results';back.addEventListener('click',()=>{section.classList.add('hidden');$('#resultsSection').classList.remove('hidden')});
  info.append(h,meta,genres,overview,back);wrap.append(img,info);section.append(wrap);
  const cast=(d.credits?.cast||[]).slice(0,12);
  if(cast.length){const s=addSection('Cast');const grid=document.createElement('div');grid.className='people';cast.forEach(p=>{const card=document.createElement('div');card.className='person';const photo=document.createElement('img');photo.loading='lazy';photo.src=p.profile_path?'https://image.tmdb.org/t/p/w342'+p.profile_path:'';photo.alt='';const text=document.createElement('div');const name=document.createElement('b');name.textContent=p.name||'Unknown';const role=document.createElement('span');role.className='muted';role.textContent=p.character||'';text.append(name,role);card.append(photo,text);grid.append(card)});s.append(grid)}
  const crew=(d.credits?.crew||[]).filter(p=>['Director','Creator','Executive Producer','Writer'].includes(p.job)).slice(0,8);
  if(crew.length){const s=addSection(type==='tv'?'Creators & crew':'Director & crew');const p=document.createElement('p');p.textContent=crew.map(x=>x.name+' — '+x.job).join(' · ');s.append(p)}
  const videos=(d.videos?.results||[]).filter(v=>v.site==='YouTube'&&['Trailer','Teaser'].includes(v.type));
  if(videos.length){const s=addSection('Trailers');videos.slice(0,3).forEach(v=>{const a=document.createElement('a');a.className='trailer';a.href='https://www.youtube.com/watch?v='+encodeURIComponent(v.key);a.target='_blank';a.rel='noopener noreferrer';a.textContent='▶ '+(v.name||v.type);s.append(a,document.createElement('br'))})}
  const region=d['watch/providers']?.results?.IN;
  if(region){const s=addSection('Where to watch · India');['flatrate','rent','buy','free'].forEach(kind=>{const list=region[kind]||[];if(list.length){const p=document.createElement('p');p.textContent=kind[0].toUpperCase()+kind.slice(1)+': '+list.map(x=>x.provider_name).join(', ');s.append(p)}});if(region.link){const a=document.createElement('a');a.href=region.link;a.target='_blank';a.rel='noopener noreferrer';a.textContent='View availability';s.append(a)}}
  if(type==='tv'&&(d.seasons||[]).length){const s=addSection('Seasons');(d.seasons||[]).filter(x=>x.season_number>0).forEach(x=>{const row=document.createElement('div');row.className='season';const b=document.createElement('b');b.textContent=x.name||('Season '+x.season_number);const p=document.createElement('span');p.className='muted';p.textContent=(x.episode_count||0)+' episodes'+(x.air_date?' · '+x.air_date:'');row.append(b,p);s.append(row)})}
  const recHead=addSection('You might also like');const recGrid=document.createElement('div');recGrid.className='grid';recHead.append(recGrid);
  const rec=await api('/api/recommendations?type='+type+'&id='+id);renderGrid(recGrid,rec.results||[],type);status.textContent='';
 }catch(e){status.textContent=e.message}
}
</script></body></html>
        """.trimIndent()
    }
}
