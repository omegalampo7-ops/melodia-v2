package com.melodia

import android.media.MediaPlayer
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.melodia.net.Catalog
import com.melodia.net.Deezer
import com.melodia.net.Fingerprint
import com.melodia.net.Query
import com.melodia.net.Similar
import com.melodia.net.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

val Cream = Color(0xFFF5F0E6)
val Ink = Color(0xFF17140F)
val Muted = Color(0xFF7A7062)
val CardBg = Color(0xFFFFFFFF)
val Line = Color(0xFFE3DAC8)
val Accent = Color(0xFFC6402A)
val Soft = Color(0xFFEDE4D3)

/** One player for the whole app: the seed and every row play here, nothing is downloaded. */
object Player {
  var playing by mutableStateOf<String?>(null)
  private var mp: MediaPlayer? = null

  fun toggle(url: String?) {
    if (url == null) return
    if (playing == url) { stop(); return }
    stop()
    runCatching {
      val p = MediaPlayer()
      p.setAudioAttributes(
        android.media.AudioAttributes.Builder()
          .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
          .setContentType(android.media.AudioAttributes.CONTENT_TYPE_MUSIC)
          .build()
      )
      p.setDataSource(url)
      p.setOnPreparedListener { player ->
        android.util.Log.i("Melodia", "play prepared, duration=" + player.duration)
        player.start()
        // Proof that sound is actually moving, not just that a player exists.
        Thread {
          var n = 0
          while (n < 15 && playing == url) {
            runCatching { android.util.Log.i("Melodia", "pos " + player.currentPosition) }
            n++
            try { Thread.sleep(2000) } catch (e: InterruptedException) { break }
          }
        }.start()
      }
      p.setOnCompletionListener { android.util.Log.i("Melodia", "play completed"); stop() }
      p.setOnErrorListener { _, what, extra ->
        android.util.Log.e("Melodia", "play error what=" + what + " extra=" + extra + " url=" + url)
        stop(); true
      }
      p.prepareAsync()
      mp = p
      playing = url
    }.onFailure { stop() }
  }

  fun stop() {
    runCatching { mp?.stop(); mp?.release() }
    mp = null
    playing = null
  }
}

/** Reads title and artist tags from a picked audio file. No audio is uploaded and none is shown as a result. */
fun readTags(ctx: android.content.Context, uri: android.net.Uri): Pair<String, String> {
  var title = ""
  var artist = ""
  try {
    val r = android.media.MediaMetadataRetriever()
    r.setDataSource(ctx, uri)
    title = r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_TITLE)?.trim().orEmpty()
    artist = r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_ARTIST)?.trim().orEmpty()
    r.release()
  } catch (e: Throwable) {
    android.util.Log.e("Melodia", "tag read failed: " + e, e)
  }
  // No guess from the file name here: the recognition step reads the name properly and refuses
  // names like "track01", which used to be searched as if they were a song.
  return title to artist
}

/** The picked file's display name, as the phone shows it. Never leaves the device. */
fun fileNameOf(ctx: android.content.Context, uri: android.net.Uri): String? = runCatching {
  ctx.contentResolver.query(uri, null, null, null, null)?.use { c ->
    val i = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
    if (i >= 0 && c.moveToFirst()) c.getString(i) else null
  } ?: uri.lastPathSegment?.substringAfterLast('/')
}.getOrNull()

class MainActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    // Probe runs only when asked for explicitly, so a fingerprint failure can never take the app down.
    if (intent?.getBooleanExtra("fp_probe", false) == true) Fingerprint.probe(this)
    setContent { App() }
  }
}

@Composable
fun App() {
  val ctx = LocalContext.current
  val scope = rememberCoroutineScope()
  LaunchedEffect(Unit) { LocalOpen.attach(ctx) }
  var text by remember { mutableStateOf("") }
  var busy by remember { mutableStateOf(false) }
  var stage by remember { mutableStateOf("") }
  var seed by remember { mutableStateOf<Track?>(null) }
  var results by remember { mutableStateOf<List<Track>>(emptyList()) }
  var error by remember { mutableStateOf<String?>(null) }
  var note by remember { mutableStateOf("") }
  var lastQuery by remember { mutableStateOf("") }
  var nearFile by remember { mutableStateOf(false) }
  var settled by remember { mutableStateOf("") }
  var settledSure by remember { mutableStateOf(true) }
  var rowFacts by remember { mutableStateOf<Map<Long, Pair<Int?, String>>>(emptyMap()) }
  var pendingQuery by remember { mutableStateOf<String?>(null) }
  val focus = remember { FocusRequester() }
  val keyboard = LocalSoftwareKeyboardController.current
  // Open straight into the field with the keyboard up, so there is nothing to hunt for.
  LaunchedEffect(Unit) {
    runCatching { focus.requestFocus(); keyboard?.show() }
    val q = (ctx as? android.app.Activity)?.intent?.getStringExtra("q")
    if (!q.isNullOrBlank()) pendingQuery = q
  }

  fun submit(typed: String, retried: Boolean = false) {
    if (typed.isBlank() || busy) return
    // A pasted link is not a search phrase. Resolve it to artist and title first, through the
    // platform's public metadata only: no audio is downloaded for any platform.
    if (Catalog.isLink(typed)) {
      busy = true; error = null; stage = "بفتح اللينك…"
      scope.launch {
        val s = withContext(Dispatchers.IO) { runCatching { Catalog.resolve(typed) }.getOrNull() }
        busy = false; stage = ""
        if (s == null) {
          error = "اللينك ده مش قادر أقراه. جرّب لينك يوتيوب أو ساوندكلاود، أو اكتب اسم الأغنية."
          return@launch
        }
        val q = listOf(s.artist, s.title).filter { it.isNotBlank() }.joinToString(" ")
        note = if (s.artist.isBlank()) "من اللينك: " + s.title else "من اللينك: " + s.artist + " - " + s.title
        text = q
        submit(q)
      }
      return
    }
    lastQuery = typed
    busy = true
    error = null
    stage = "بيدوّر في الكتالوج…"
    val engine = Similar(ctx)
    // Same query, same answer. Pinned seed, pinned list, identical order, across restarts.
    val uid = android.os.Process.myUid()
    val rxBefore = android.net.TrafficStats.getUidRxBytes(uid)
    fun logNet(tag: String) {
      val rx = android.net.TrafficStats.getUidRxBytes(uid)
      android.util.Log.i("Melodia", "net " + tag + " rx=" + (rx - rxBefore) + " bytes query=" + typed)
    }
    val remembered = engine.cachedAnswer(typed)
    if (remembered != null) {
      logNet("cached")
      seed = remembered.first
      results = remembered.second
      nearFile = false
      stage = ""
      busy = false
      return
    }
    // The old list stays on screen while the new one is being built: a dropped connection
    // must never leave him looking at an empty screen.
    scope.launch {
      val answer = withContext(Dispatchers.IO) {
        runCatching { engine.resolve(typed) }.getOrNull()
      }
      if (answer == null) {
        logNet("nomatch")
        busy = false
        stage = ""
        // The catalogue could not place the phrase. Ask the free keyless catalogues once, and only
        // then re-run the same search with the name they give. A search that answered never comes
        // here, so the rows and their order are exactly what they were.
        val guessed = if (retried) null else withContext(Dispatchers.IO) {
          runCatching {
            com.melodia.net.Recognition.orchestrator().identify(
              com.melodia.net.Ask(com.melodia.net.Ask.Kind.TEXT, text = typed)
            )
          }.getOrNull()
        }?.hit
        val again = com.melodia.net.Retry.query(typed, answerFound = false, guessed = guessed)
        if (again != null) {
          note = "قربت منه: " + again
          text = again
          submit(again, retried = true)
          return@launch
        }
        results = emptyList()
        rowFacts = emptyMap()
        settled = ""
        error = "مفيش نتايج للبحث ده. لو معاك لينك الأغنية، الصقه وهنجيب اللي قريب منها."
        return@launch
      }
      seed = answer.seed
      results = answer.rows.map { it.track }
      rowFacts = answer.rows.associate { it.track.id to (it.percent to it.reason) }
      settled = answer.artist
      settledSure = answer.confidence >= 0.7
      android.util.Log.i("Melodia", "answer q='" + typed + "' artist=" + answer.artist +
        " conf=" + answer.confidence + " rows=" + answer.rows.size)
      for (r in answer.rows) {
        android.util.Log.i("Melodia", "row " + (r.percent ?: "-") + "% | " + r.track.artist + " - " +
          r.track.title + " | " + r.reason)
      }
      nearFile = false
      logNet("search")
      error = null
      stage = ""
      busy = false
      return@launch
    }
  }

  // Harness hook: "am start --es q <text>" runs one search and logs its answer.
  LaunchedEffect(pendingQuery) {
    val q = pendingQuery
    if (!q.isNullOrBlank()) { text = q; pendingQuery = null; submit(q) }
  }

  val picker = androidx.activity.compose.rememberLauncherForActivityResult(
    androidx.activity.result.contract.ActivityResultContracts.OpenDocument()
  ) { uri ->
    if (uri != null && !busy) {
      note = ""
      scope.launch {
        val tags = withContext(Dispatchers.IO) { readTags(ctx, uri) }
        val fp = withContext(Dispatchers.IO) { Fingerprint.of(ctx, uri) }
        android.util.Log.i("Melodia", "fp file len=" + (fp?.first?.length ?: -1) + " dur=" + (fp?.second ?: -1))
        val title = tags.first
        val artist = tags.second
        if (title.isBlank()) {
          // No tags: identify from what is already on the phone - the file's own name - and then
          // from the free catalogues. Nothing here needs an account, a key or a sign-up.
          stage = "بدوّر على اسم الأغنية…"
          val ask = com.melodia.net.Ask(
            com.melodia.net.Ask.Kind.AUDIO,
            fingerprint = fp?.first,
            durationSeconds = fp?.second ?: 0,
            fileName = fileNameOf(ctx, uri)
          )
          val out = withContext(Dispatchers.IO) { com.melodia.net.Recognition.orchestrator().identify(ask) }
          stage = ""
          android.util.Log.i("Melodia", "identify file tried=" + out.tried + " timedOut=" + out.timedOut +
            " failed=" + out.failed + " hit=" + (out.hit?.artist ?: "-") + " / " + (out.hit?.title ?: "-"))
          val hit = out.hit
          if (hit == null) {
            error = when {
              out.timedOut.isNotEmpty() -> "النت اتأخر. جرّب تاني بعد شوية، أو اكتب اسم الأغنية فوق."
              out.failed.isNotEmpty() -> "التعرّف وقع دلوقتي. اكتب اسم الأغنية فوق وجرّب."
              else -> "الملف مفيهوش اسم أغنية، واسم الملف مش واضح. اكتب الاسم فوق وجرّب."
            }
            return@launch
          }
          note = "من الملف: " + listOf(hit.artist, hit.title).filter { it.isNotBlank() }.joinToString(" - ")
          text = listOf(hit.artist, hit.title).filter { it.isNotBlank() }.joinToString(" ")
          submit(text)
          return@launch
        }
        note = if (artist.isBlank()) "من الملف: " + title else "من الملف: " + artist + " - " + title
        text = if (artist.isBlank()) title else artist + " " + title
        submit(text)
      }
    }
  }

  Surface(Modifier.fillMaxSize(), color = Cream) {
    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 28.dp)) {
      Text("ميلوديا", color = Accent, fontSize = 13.sp, fontWeight = FontWeight.Bold)
      Spacer(Modifier.height(6.dp))
      Text(
        if (results.isEmpty()) "إيه الأغنية اللي شبه اللي في دماغك؟" else "أغاني حاسس إنها قريبة منها",
        color = Ink, fontSize = 24.sp, fontWeight = FontWeight.Bold, lineHeight = 30.sp
      )
      Spacer(Modifier.height(14.dp))

      OutlinedTextField(
        value = text,
        onValueChange = { text = it },
        placeholder = { Text("اسم أغنية أو لينك يوتيوب", color = Muted, fontSize = 14.sp) },
        singleLine = true,
        shape = RoundedCornerShape(14.dp),
        colors = OutlinedTextFieldDefaults.colors(
          focusedBorderColor = Accent,
          unfocusedBorderColor = Line,
          focusedContainerColor = CardBg,
          unfocusedContainerColor = CardBg,
          focusedTextColor = Ink,
          unfocusedTextColor = Ink
        ),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { submit(text) }),
        modifier = Modifier.fillMaxWidth().focusRequester(focus)
      )
      Spacer(Modifier.height(10.dp))
      Box(
        Modifier
          .fillMaxWidth()
          .height(50.dp)
          .clip(RoundedCornerShape(14.dp))
          .background(if (busy) Soft else Accent)
          .clickable(enabled = !busy) { submit(text) },
        contentAlignment = Alignment.Center
      ) {
        Text(if (busy) "شغّال…" else "دوّر", color = if (busy) Muted else Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
      }

      if (settled.isNotBlank() && results.isNotEmpty()) {
        Spacer(Modifier.height(8.dp))
        Text(
          if (settledSure) "المطرب: " + settled else "المطرب: " + settled + " (مش متأكد)",
          color = if (settledSure) Muted else Accent, fontSize = 12.sp
        )
      }

      Spacer(Modifier.height(10.dp))
      Box(
        Modifier.fillMaxWidth().height(42.dp).clip(RoundedCornerShape(12.dp)).background(Soft)
          .clickable(enabled = !busy) { picker.launch(arrayOf("audio/*")) },
        contentAlignment = Alignment.Center
      ) {
        Text("أو اختار ملف صوتي من تليفونك", color = Ink, fontSize = 14.sp)
      }
      if (note.isNotEmpty()) {
        Spacer(Modifier.height(8.dp))
        Text(note, color = Muted, fontSize = 12.sp)
      }

      if (stage.isNotEmpty()) {
        Spacer(Modifier.height(12.dp))
        Text(stage, color = Muted, fontSize = 13.sp)
      }
      error?.let {
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
          Text(it, color = Accent, fontSize = 13.sp, modifier = Modifier.weight(1f))
          Spacer(Modifier.width(10.dp))
          Text(
            "جرّب تاني",
            color = Accent,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier
              .clip(RoundedCornerShape(10.dp))
              .background(Soft)
              .clickable(enabled = !busy) { submit(lastQuery) }
              .padding(horizontal = 12.dp, vertical = 8.dp)
          )
        }
      }

      seed?.let { s ->
        Spacer(Modifier.height(18.dp))
        SeedCard(s)
      }

      if (results.isNotEmpty()) {
        Spacer(Modifier.height(16.dp))
        Text(if (nearFile) "أغاني قريبة من الملف" else "الأقرب الأول", color = Muted, fontSize = 12.sp)
        Spacer(Modifier.height(8.dp))
        LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxSize()) {
          items(results) { t -> ResultRow(t, rowFacts[t.id]) }
          item { Spacer(Modifier.height(20.dp)) }
        }
      } else if (seed == null) {
        Spacer(Modifier.height(40.dp))
        Text(
          "اكتب اسم الأغنية أو الصق لينك، وهتلاقي أغاني حاسس إنها قريبة منها، وتقدر تسمعها هنا على طول.",
          color = Muted, fontSize = 14.sp, lineHeight = 22.sp, textAlign = TextAlign.Start
        )
      }
    }
  }
}

@Composable
fun Cover(url: String?, size: Int, corner: Int) {
  Box(
    Modifier.size(size.dp).clip(RoundedCornerShape(corner.dp)).background(Soft),
    contentAlignment = Alignment.Center
  ) {
    if (url != null) {
      AsyncImage(model = url, contentDescription = null, modifier = Modifier.fillMaxSize())
    } else {
      Text("♪", color = Muted, fontSize = (size / 3).sp)
    }
  }
}

@Composable
fun PlayButton(url: String?, big: Boolean) {
  val playing = url != null && Player.playing == url
  Box(
    Modifier
      .size(if (big) 44.dp else 34.dp)
      .clip(CircleShape)
      .background(if (playing) Accent else Soft)
      .clickable(enabled = url != null) { Player.toggle(url) },
    contentAlignment = Alignment.Center
  ) {
    Text(if (playing) "❚❚" else "▶", color = if (playing) Color.White else Ink, fontSize = if (big) 15.sp else 12.sp)
  }
}

@Composable
fun SeedCard(t: Track) {
  Row(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(CardBg).padding(12.dp),
    verticalAlignment = Alignment.CenterVertically
  ) {
    Cover(t.cover, 78, 12)
    Spacer(Modifier.width(12.dp))
    Column(Modifier.weight(1f)) {
      Text(t.title, color = Ink, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
      Spacer(Modifier.height(3.dp))
      Text(t.artist, color = Muted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    Spacer(Modifier.width(10.dp))
    PlayButton(t.preview, true)
  }
}

@Composable
fun ResultRow(t: Track, fact: Pair<Int?, String>? = null) {
  Row(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(CardBg).padding(10.dp),
    verticalAlignment = Alignment.CenterVertically
  ) {
    Cover(t.cover, 54, 10)
    Spacer(Modifier.width(12.dp))
    Column(Modifier.weight(1f)) {
      Text(t.title, color = Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
      Spacer(Modifier.height(2.dp))
      Text(t.artist, color = Muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
      val p = fact?.first
      val why = fact?.second.orEmpty()
      if (p != null) {
        Spacer(Modifier.height(2.dp))
        Text(p.toString() + "% · " + why, color = Accent, fontSize = 11.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
      } else if (why.isNotBlank()) {
        Spacer(Modifier.height(2.dp))
        Text(why, color = Muted, fontSize = 11.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
      }
    }
    Spacer(Modifier.width(8.dp))
    if (t.link != null) {
      Text(
        "افتح",
        color = Accent,
        fontSize = 13.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.clickable {
          LocalOpen.ctx?.let { c ->
            runCatching {
              val i = android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(t.link))
              i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
              c.startActivity(i)
            }
          }
        }.padding(horizontal = 8.dp, vertical = 6.dp)
      )
      Spacer(Modifier.width(4.dp))
    }
    PlayButton(t.preview, false)
  }
}

/** Holds a context for the "افتح" action without threading one through every row. */
object LocalOpen {
  var ctx: android.content.Context? = null
    private set

  fun attach(c: android.content.Context) { ctx = c.applicationContext }
}
