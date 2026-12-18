package org.gotson.komga.infrastructure.jooq.main

import java.math.BigDecimal
import java.text.Normalizer

internal fun normalizedTitle(value: String) =
  Normalizer.normalize(value, Normalizer.Form.NFKC).lowercase().trim().replace(Regex("""[\s\p{Z}]+"""), " ")

internal data class ChapterKey(
  val volume: BigDecimal?,
  val number: BigDecimal,
  val special: String,
)

private const val decimal = """\d+(?:\.\d+)?"""
private val chapter = Regex("""(?i)(?<![\p{L}\d])(?:chapter|chap|ch|c|#)\.?\s*($decimal)(?![\d.]|\p{L})""")
private val volume = Regex("""(?i)(?<![\p{L}\d])(?:volume|vol|v)\.?\s*($decimal)(?![\d.])""")
private val plain = Regex("""^($decimal)$""")
private val special = Regex("""(?i)\b(?:special|extra|bonus|omake|side story|interlude|prologue|epilogue)\b""")
private val ambiguous = Regex("""(?i)\b(?:part|pt|version|ver)\.?\s*[\da-z]+|[–-]\s*\d|[/+]|\d\s*~\s*\d""")

private fun String.numeric() = toBigDecimal().stripTrailingZeros()

// The scanner's ordinal is only a sort hint. It is not a chapter identifier.
internal fun chapterKey(
  name: String,
  title: String,
  metadata: String,
  ordinal: Int,
  locked: Boolean,
): ChapterKey? {
  val fields = mutableSetOf(normalizedTitle(name), normalizedTitle(title))
  if (locked || metadata != ordinal.toString()) fields += normalizedTitle(metadata)
  val volumes = fields.flatMap { volume.findAll(it).map { m -> m.groupValues[1].numeric() } }.distinct()
  if (volumes.size > 1) return null
  val numbers = mutableSetOf<BigDecimal>()
  val specials = mutableSetOf<String>()
  for (field in fields) {
    val text = volume.replace(field, " ").trim()
    val matches = chapter.findAll(text).toList()
    if (matches.size > 1 || ambiguous.containsMatchIn(text)) return null
    matches.singleOrNull()?.let { numbers += it.groupValues[1].numeric() }
    if (plain.matches(text)) numbers += text.numeric()
    special.find(text)?.let { specials += text.substring(it.range.first) }
  }
  if (specials.size > 1) return null
  return ChapterKey(volumes.singleOrNull(), numbers.singleOrNull() ?: return null, specials.singleOrNull().orEmpty())
}
