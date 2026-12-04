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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.melodia.net.Deezer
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
      p.setOnPreparedListener { it.start() }
      p.setOnCompletionListener { stop() }
      p.setOnErrorListener { _, _, _ -> stop(); true }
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

class MainActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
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

  fun run() {
    val typed = text.trim()
    if (typed.isEmpty() || busy) return
    busy = true
    error = null
    results = emptyList()
    seed = null
    stage = "بيدوّر في الكتالوج…"
    scope.launch {
      val found = withContext(Dispatchers.IO) {
        runCatching {
          val query = if (Deezer.looksLikeLink(typed)) (Deezer.titleFromLink(typed) ?: typed) else typed
          Deezer.search(query, 25)
        }
      }
      if (found.isFailure) {
        error = "النت مقطوع. اتأكد من الاتصال وجرّب تاني."
        stage = ""
        busy = false
        return@launch
      }
      val first = found.getOrNull().orEmpty().firstOrNull()
      if (first == null) {
        error = "مش لاقي الأغنية دي في الكتالوج. جرّب اسم تاني."
        stage = ""
        busy = false
        return@launch
      }
      seed = first
      Player.toggle(first.preview)
      stage = "بيحلّل الصوت…"
      val similar = runCatching {
        Similar(ctx).find(first) { done, total ->
          scope.launch { stage = if (total > 0) "بيحلّل " + done + " من " + total else "بيحلّل الصوت…" }
        }
      }.getOrDefault(emptyList())
      results = similar
      if (similar.isEmpty()) error = "لقيتها، بس مفيش نتايج اتقارنت. جرّب تاني بعد شوية."
      stage = ""
      busy = false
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
        keyboardActions = KeyboardActions(onSearch = { run() }),
        modifier = Modifier.fillMaxWidth()
      )
      Spacer(Modifier.height(10.dp))
      Box(
        Modifier
          .fillMaxWidth()
          .height(50.dp)
          .clip(RoundedCornerShape(14.dp))
          .background(if (busy) Soft else Accent)
          .clickable(enabled = !busy) { run() },
        contentAlignment = Alignment.Center
      ) {
        Text(if (busy) "شغّال…" else "دوّر", color = if (busy) Muted else Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
      }

      if (stage.isNotEmpty()) {
        Spacer(Modifier.height(12.dp))
        Text(stage, color = Muted, fontSize = 13.sp)
      }
      error?.let {
        Spacer(Modifier.height(12.dp))
        Text(it, color = Accent, fontSize = 13.sp)
      }

      seed?.let { s ->
        Spacer(Modifier.height(18.dp))
        SeedCard(s)
      }

      if (results.isNotEmpty()) {
        Spacer(Modifier.height(16.dp))
        Text("الأقرب الأول", color = Muted, fontSize = 12.sp)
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
