package com.melodia.net

/**
 * Turns whatever we were given - a typed line, a filename, a tag - into the set of queries
 * worth trying against the catalogue, in order. Arabic, Cyrillic and Latin all get a turn,
 * because the catalogue stores the same song under several spellings.
 */
object Query {

  private val AR_DIACRITICS = Regex("[\\u064B-\\u0652\\u0670\\u06D6-\\u06ED]")
  private val BRACKETS = Regex("[\\(\\[\\{].*?[\\)\\]\\}]")
  private val NOISE = Regex(
    "(?i)\\b(official|original|audio|video|lyrics?|remaster(ed)?|hd|hq|mv|clip|" +
      "نسخة|الأصلية|اصليه|فيديو|كليب|صوتي|كلمات)\\b"
  )
  private val EXT = Regex("(?i)\\.(mp3|m4a|aac|wav|flac|ogg|opus|wma)$")
  private val SEP = Regex("\\s*[-–—|]\\s*")

  fun stripArabic(s: String): String = s
    .replace(AR_DIACRITICS, "")
    .replace("\u0640", "")                 // tatweel
    .replace('\u0623', '\u0627')           // أ -> ا
    .replace('\u0625', '\u0627')           // إ -> ا
    .replace('\u0622', '\u0627')           // آ -> ا
    .replace('\u0649', '\u064A')           // ى -> ي
    .replace('\u0629', '\u0647')           // ة -> ه
    .replace('\u0624', '\u0648')           // ؤ -> و
    .replace('\u0626', '\u064A')           // ئ -> ي
    .replace(Regex("\\s+"), " ")
    .trim()

  fun clean(s: String): String = s
    .replace(EXT, "")
    .replace('_', ' ')
    .replace(BRACKETS, " ")
    .replace(NOISE, " ")
    .replace(Regex("\\s+"), " ")
    .trim()

  /** Latin reading of Cyrillic, close enough for a catalogue search. */
  fun latinFromCyrillic(s: String): String {
    val map = mapOf(
      'а' to "a", 'б' to "b", 'в' to "v", 'г' to "g", 'д' to "d", 'е' to "e", 'ё' to "e",
      'ж' to "zh", 'з' to "z", 'и' to "i", 'й' to "y", 'к' to "k", 'л' to "l", 'м' to "m",
      'н' to "n", 'о' to "o", 'п' to "p", 'р' to "r", 'с' to "s", 'т' to "t", 'у' to "u",
      'ф' to "f", 'х' to "kh", 'ц' to "ts", 'ч' to "ch", 'ш' to "sh", 'щ' to "sch",
      'ъ' to "", 'ы' to "y", 'ь' to "", 'э' to "e", 'ю' to "yu", 'я' to "ya"
    )
    val sb = StringBuilder()
    for (c in s.lowercase()) sb.append(map[c] ?: c)
    return sb.toString()
  }

  /** Latin reading of Arabic, the usual informal spelling people search with. */
  fun latinFromArabic(s: String): String {
    val map = mapOf(
      'ا' to "a", 'ب' to "b", 'ت' to "t", 'ث' to "th", 'ج' to "g", 'ح' to "h", 'خ' to "kh",
      'د' to "d", 'ذ' to "z", 'ر' to "r", 'ز' to "z", 'س' to "s", 'ش' to "sh", 'ص' to "s",
      'ض' to "d", 'ط' to "t", 'ظ' to "z", 'ع' to "a", 'غ' to "gh", 'ف' to "f", 'ق' to "q",
      'ك' to "k", 'ل' to "l", 'م' to "m", 'ن' to "n", 'ه' to "h", 'و' to "o", 'ي' to "i",
      'ء' to "", 'ئ' to "e", 'ؤ' to "o", 'ى' to "a", 'ة' to "a"
    )
    val sb = StringBuilder()
    for (c in stripArabic(s)) sb.append(map[c] ?: c)
    return sb.toString()
  }

  fun artistTitle(raw: String): Pair<String, String> = splitArtistTitle(clean(raw))


  /**
   * Only for names that the normal list could not place: every contiguous run of two or three
   * words, in the original script and in Latin letters. This is what finds "Dr Livesey" inside
   * "Данил Бум Dr Livesey Walking". Costs extra queries, so it is only used when the first pass
   * comes back empty or weak.
   */
  fun looseVariants(raw: String): List<String> {
    val out = LinkedHashSet<String>()
    fun windows(s: String) {
      val w = s.split(" ").filter { it.isNotBlank() }
      if (w.size < 2) return
      for (n in 4 downTo 2) {
        for (i in 0..(w.size - n)) {
          val t = w.subList(i, i + n).joinToString(" ")
          if (t.length >= 4) out.add(t)
        }
      }
    }
    val cleaned = clean(raw)
    windows(cleaned)
    windows(stripArabic(cleaned))
    windows(latinFromCyrillic(cleaned))
    windows(latinFromArabic(cleaned))
    return out.toList().take(24)
  }

  /** How much of the query the top results actually contain, 0..1. */
  fun matchScore(query: String, results: List<Pair<String, String>>): Double {
    val tokens = clean(query).lowercase().split(" ").filter { it.length > 2 }
    if (tokens.isEmpty()) return if (results.isNotEmpty()) 0.5 else 0.0
    val phrase = clean(query).lowercase().replace(Regex("\\s+"), " ").trim()
    var best = 0.0
    for ((title, artist) in results.take(3)) {
      val blob = (title + " " + artist).lowercase()
      // Whole words only: "бум" must not score against "барабум".
      val hit = tokens.count { t ->
        Regex("(?<![\\p{L}\\p{N}])" + Regex.escape(t) + "(?![\\p{L}\\p{N}])").containsMatchIn(blob)
      }
      // A title that IS the query beats a title that merely contains it, which beats loose word overlap.
      val titleOnly = clean(title).lowercase().trim()
      val whole = when {
        phrase.isEmpty() -> 0.0
        titleOnly == phrase -> 1.0
        blob.contains(phrase) -> 0.8
        else -> 0.6 * hit.toDouble() / tokens.size
      }
      best = maxOf(best, whole)
    }
    return best
  }

  private fun splitArtistTitle(s: String): Pair<String, String> {
    val parts = s.split(SEP, limit = 2)
    return if (parts.size == 2) parts[0].trim() to parts[1].trim() else "" to s.trim()
  }

  /**
   * Every query worth trying, most specific first, de-duplicated, case-insensitive.
   * The first one that returns a hit wins.
   */
  fun variants(raw: String): List<String> {
    val out = LinkedHashSet<String>()
    val cleaned = clean(raw)
    fun add(vararg xs: String) {
      for (x in xs) {
        val t = x.replace(Regex("\\s+"), " ").trim()
        if (t.length >= 2) out.add(t)
      }
    }
    add(raw.trim(), cleaned)

    val arClean = stripArabic(cleaned)
    add(arClean)
    add(latinFromArabic(cleaned))
    add(latinFromCyrillic(cleaned))

    val (artist, title) = splitArtistTitle(cleaned)
    if (artist.isNotEmpty()) {
      add("$artist $title", title, artist)
      val aAr = stripArabic(artist); val tAr = stripArabic(title)
      add("$aAr $tAr", tAr, aAr)
      add(latinFromArabic(artist) + " " + latinFromArabic(title))
      add(latinFromCyrillic(artist) + " " + latinFromCyrillic(title))
    }
    return out.toList()
  }
}
