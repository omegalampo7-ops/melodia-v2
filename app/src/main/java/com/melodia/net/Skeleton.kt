package com.melodia.net

/**
 * Name matching that survives Arabic and Latin spellings of the same artist.
 * "احمد مكي" and "Ahmed Mekky" both reduce to consonant skeletons that are close enough to pair;
 * "احمد مكي" and "Ahmed Kamel" do not.
 */
object Skeleton {

  private val AR = mapOf(
    'ا' to "a", 'ب' to "b", 'ت' to "t", 'ث' to "th", 'ج' to "g", 'ح' to "h", 'خ' to "kh",
    'د' to "d", 'ذ' to "z", 'ر' to "r", 'ز' to "z", 'س' to "s", 'ش' to "sh", 'ص' to "s",
    'ض' to "d", 'ط' to "t", 'ظ' to "z", 'ع' to "a", 'غ' to "gh", 'ف' to "f", 'ق' to "q",
    'ك' to "k", 'ل' to "l", 'م' to "m", 'ن' to "n", 'ه' to "h", 'و' to "o", 'ي' to "i",
    'ى' to "i", 'ة' to "h", 'أ' to "a", 'إ' to "a", 'آ' to "a", 'ؤ' to "o", 'ئ' to "i"
  )

  private fun latin(s: String): String {
    val sb = StringBuilder()
    for (c in s.lowercase()) sb.append(AR[c] ?: c)
    return sb.toString()
  }

  /** Consonant skeleton: transliterate, drop everything that is not a letter or digit, drop vowels. */
  fun of(raw: String): String {
    val s = latin(Query.stripArabic(raw)).lowercase().replace(Regex("[^a-z0-9]"), "")
      .replace(Regex("([a-z])\\1+"), "$1")
    return s.replace(Regex("[aeiou]"), "")
  }

  /** 0..1 similarity of two skeletons. */
  fun similarity(a: String, b: String): Double {
    if (a.isEmpty() || b.isEmpty()) return 0.0
    val d = levenshtein(a, b).toDouble()
    return 1.0 - d / maxOf(a.length, b.length)
  }

  private fun levenshtein(a: String, b: String): Int {
    var prev = IntArray(b.length + 1) { it }
    var cur = IntArray(b.length + 1)
    for (i in 1..a.length) {
      cur[0] = i
      for (j in 1..b.length) {
        val cost = if (a[i - 1] == b[j - 1]) 0 else 1
        cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + cost)
      }
      val t = prev; prev = cur; cur = t
    }
    return prev[b.length]
  }
}
