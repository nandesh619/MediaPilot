package app.mediapilot

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import app.mediapilot.tmdb.TmdbClient
import app.mediapilot.tmdb.TmdbMediaType
import io.ktor.server.application.*
import io.ktor.server.engine.embeddedServer
import io.ktor.server.cio.CIO
import io.ktor.server.response.*
import io.ktor.server.request.*
import io.ktor.server.routing.*
import io.ktor.http.*
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

class MediaPilotWebService : Service() {
    private var server: io.ktor.server.engine.ApplicationEngine? = null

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
                    get("/") {
                        call.respondText(WEB_PAGE, ContentType.Text.Html)
                    }
                    get("/api/status") {
                        if (!authorized(call.request.headers["X-MediaPilot-Token"])) {
                            call.respond(HttpStatusCode.Unauthorized, "Unauthorized")
                        } else {
                            call.respondText("{\"service\":\"MediaPilot Web\",\"status\":\"running\"}", ContentType.Application.Json)
                        }
                    }
                    get("/api/search") {
                        if (!authorized(call.request.headers["X-MediaPilot-Token"])) {
                            call.respond(HttpStatusCode.Unauthorized, "Unauthorized")
                            return@get
                        }
                        val query = call.request.queryParameters["q"].orEmpty().trim()
                        val type = call.request.queryParameters["type"].orEmpty()
                        if (query.isBlank() || type !in listOf("movie", "tv")) {
                            call.respond(HttpStatusCode.BadRequest, "Provide q and type=movie or tv")
                            return@get
                        }
                        val prefs = getSharedPreferences("mediapilot", MODE_PRIVATE)
                        val apiKey = prefs.getString("tmdb_api_key", "").orEmpty()
                        try {
                            val mediaType = if (type == "movie") TmdbMediaType.MOVIE else TmdbMediaType.TV
                            val results = TmdbClient().search(apiKey, query, mediaType)
                            val json = JSONArray()
                            results.forEach { title ->
                                json.put(JSONObject()
                                    .put("id", title.id)
                                    .put("type", type)
                                    .put("title", title.title)
                                    .put("year", title.year ?: JSONObject.NULL)
                                    .put("overview", title.overview)
                                    .put("poster", title.posterUrl ?: JSONObject.NULL)
                                    .put("rating", title.voteAverage))
                            }
                            call.respondText(json.toString(), ContentType.Application.Json)
                        } catch (error: Exception) {
                            call.respond(HttpStatusCode.BadGateway, error.message ?: "Search failed")
                        }
                    }
                }
            }.start(wait = false)
            getSharedPreferences("mediapilot", MODE_PRIVATE).edit().putBoolean(RUNNING_PREF, true).apply()
        }
        return START_STICKY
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
            .setContentText("Local network search is available on port $PORT")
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
<!doctype html><html><head><meta name="viewport" content="width=device-width,initial-scale=1">
<title>MediaPilot Web</title><style>
body{font:16px system-ui;max-width:760px;margin:32px auto;padding:0 16px;background:#101318;color:#f3f4f6}
input,select,button{font:inherit;padding:12px;border-radius:10px;border:1px solid #505762;background:#202630;color:inherit}
input{box-sizing:border-box;flex:1;min-width:140px}button{cursor:pointer;background:#c8e6ff;color:#10202c;border:0}
form{display:flex;gap:8px;flex-wrap:wrap;margin:20px 0}.card{display:flex;gap:14px;padding:14px;margin:12px 0;background:#202630;border-radius:14px}
img{width:76px;align-self:flex-start;border-radius:6px}.muted{color:#aab4c0;font-size:14px}#token{width:100%;box-sizing:border-box;margin-top:8px}
</style></head><body><h1>MediaPilot</h1><p class="muted">Search from your local network</p>
<label>Access token<input id="token" type="password" autocomplete="off" placeholder="Paste token from MediaPilot Settings"></label>
<form id="search"><select id="type"><option value="movie">Movies</option><option value="tv">TV shows</option></select>
<input id="q" placeholder="Search a title" required><button>Search</button></form><div id="status" class="muted"></div><main id="results"></main>
<script>
const form=document.querySelector('#search'),status=document.querySelector('#status'),results=document.querySelector('#results'),tokenInput=document.querySelector('#token');
tokenInput.value=localStorage.getItem('mediapilot_token')||'';
async function checkConnection(){if(!tokenInput.value)return;try{const r=await fetch('/api/status',{headers:{'X-MediaPilot-Token':tokenInput.value}});if(r.ok)status.textContent='Connected to MediaPilot';else status.textContent='Enter a valid access token';}catch(_){status.textContent='Cannot reach MediaPilot';}}
tokenInput.addEventListener('change',()=>{localStorage.setItem('mediapilot_token',tokenInput.value.trim());checkConnection();});
checkConnection();
form.addEventListener('submit',async e=>{e.preventDefault();status.textContent='Searching…';results.replaceChildren();
try{const r=await fetch('/api/search?q='+encodeURIComponent(document.querySelector('#q').value)+'&type='+document.querySelector('#type').value,{headers:{'X-MediaPilot-Token':tokenInput.value}});
if(!r.ok)throw new Error(r.status===401?'Invalid access token':'Search failed: '+r.status);localStorage.setItem('mediapilot_token',tokenInput.value.trim());const data=await r.json();status.textContent=data.length+' results';
for(const item of data){const card=document.createElement('article');card.className='card';if(item.poster){const img=document.createElement('img');img.src=item.poster;img.alt='';card.append(img)}
const info=document.createElement('div'),h=document.createElement('h3'),meta=document.createElement('p'),desc=document.createElement('p');h.textContent=item.title;meta.className='muted';meta.textContent=[item.year,item.rating?'★ '+item.rating.toFixed(1):''].filter(Boolean).join(' · ');desc.textContent=item.overview;info.append(h,meta,desc);card.append(info);results.append(card)}
}catch(err){status.textContent=err.message}});
</script></body></html>
        """.trimIndent()
    }
}
