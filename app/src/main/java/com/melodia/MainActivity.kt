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
  if (title.isBlank()) {
    // No tags: fall back to the file name, and say so on screen rather than pretend.
    val name = uri.lastPathSegment?.substringAfterLast('/')?.substringBeforeLast('.').orEmpty()
    title = name.replace('_', ' ').replace('-', ' ').trim()
  }
  return title to artist
}

class MainActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    Fingerprint.probe(this)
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
  val focus = remember { FocusRequester() }
  val keyboard = LocalSoftwareKeyboardController.current
  // Open straight into the field with the keyboard up, so there is nothing to hunt for.
  LaunchedEffect(Unit) {
    runCatching { focus.requestFocus(); keyboard?.show() }
  }

  fun submit(typed: String) {
    if (typed.isBlank() || busy) return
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
      val found = withContext(Dispatchers.IO) {
        runCatching {
          if (Deezer.looksLikeLink(typed)) {
            Deezer.search(Deezer.titleFromLink(typed) ?: typed, 25)
          } else {
            // Try every spelling worth trying: cleaned, Arabic-normalised, Cyrillic and Arabic
            // read in Latin letters, artist-only, title-only. First hit wins.
            // Try the spellings that usually work; keep the best-matching answer rather than
            // the first non-empty one, then fall back to word windows for names that are
            // really a sentence ("Данил Бум Dr Livesey Walking" -> "Dr Livesey").
            var best: List<Track> = emptyList()
            var bestScore = 0.0
            var bestWords = 0
            fun consider(q: String, tag: String) {
              val got = Deezer.search(q, 25)
              android.util.Log.i("Melodia", "query " + tag + ": " + q + " -> " + got.size)
              if (got.isEmpty()) return
              val sc = Query.matchScore(q, got.map { it.title to it.artist })
              val words = q.split(" ").count { it.isNotBlank() }
              // Same score: the longer spelling is the more specific one, so it wins.
              if (sc > bestScore || (sc == bestScore && words > bestWords)) {
                best = got; bestScore = sc; bestWords = words
              }
            }
            for (q in Query.variants(typed)) {
              consider(q, "tried")
              if (bestScore >= 1.0) break
            }
            if (bestScore < 0.6) {
              for (q in Query.looseVariants(typed)) {
                consider(q, "loose")
                if (bestScore >= 1.0) break
              }
            }
            android.util.Log.i("Melodia", "search score=" + bestScore + " for '" + typed + "'")
            best
          }
        }
      }
      if (found.isFailure) {
        logNet("failed")
        error = "النت مقطوع. اتأكد من الاتصال وجرّب تاني."
        stage = ""
        busy = false
        return@launch
      }
      val first = found.getOrNull().orEmpty().firstOrNull()
      if (first == null) {
        // Not in the catalogue by name. Do not dead-end: land on the artist, then on the title.
        stage = "بدوّر على صاحب الأغنية…"
        val around = engine.aroundFile(typed)
        if (around != null) {
          seed = around.first
          results = around.second
          nearFile = true
          stage = ""
          busy = false
          return@launch
        }
        error = "مش لاقي أغاني قريبة من ده دلوقتي."
        stage = ""
        busy = false
        return@launch
      }
      seed = first
      nearFile = false
      stage = "بيحلّل الصوت…"
      val similar = runCatching {
        engine.find(first, queryKey = typed) { done, total ->
          scope.launch { stage = if (total > 0) "بيحلّل " + done + " من " + total else "بيحلّل الصوت…" }
        }
      }.getOrDefault(emptyList())
      results = similar
      logNet("search")
      if (similar.isEmpty()) error = "لقيتها، بس مفيش نتايج اتقارنت. جرّب تاني بعد شوية."
      stage = ""
      busy = false
    }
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
          error = "الملف ده مفيهوش اسم أغنية. اكتب الاسم فوق وجرّب."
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
          items(results) { t -> ResultRow(t) }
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
fun ResultRow(t: Track) {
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
