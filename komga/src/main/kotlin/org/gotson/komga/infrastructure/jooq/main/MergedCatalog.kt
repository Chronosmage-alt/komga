package org.gotson.komga.infrastructure.jooq.main

import io.github.oshai.kotlinlogging.KotlinLogging
import org.jooq.DSLContext
import org.jooq.Query
import java.net.URI

private val logger = KotlinLogging.logger {}

data class MergePreview(
  val seriesId: String,
  val title: String,
  val source: String,
  val canonicalId: String,
  val chapters: Int,
)

private data class Edition(
  val id: String,
  val title: String,
  val source: String,
  val updated: String,
  val rank: Int,
  val group: List<Any?>,
)

private data class ChapterCopy(
  val id: String,
  val edition: Edition,
  val key: ChapterKey?,
  val ordinal: Int,
  val failed: Boolean,
  val previous: Boolean,
  val deleted: Boolean,
)

private val sourceLanguage = Regex("""\(([a-zA-Z]{2,3}(?:[-_][a-zA-Z]+)?)\)$""")

// Trigger invalidations coalesce scanner and asynchronous metadata writes. Rebuild
// under the SQLite writer lock so another scan cannot lose an invalidation.
internal class MergedCatalog(private val db: DSLContext) {
  fun refresh(): Boolean {
    if (db.fetchOne("select 1 from MERGE_DIRTY limit 1") != null) {
      val summaries = mutableListOf<String>()
      db.transaction { config ->
        val tx = config.dsl()
        tx.execute("update MERGE_DIRTY set LIBRARY_ID = LIBRARY_ID")
        for (row in tx.fetch("select LIBRARY_ID from MERGE_DIRTY")) {
          val id = row.get(0).toString()
          rebuild(tx, id, false) { summaries.add(it) }
          tx.execute("delete from MERGE_DIRTY where LIBRARY_ID = ?", id)
        }
      }
      summaries.forEach { summary -> logger.info { summary } }
    }
    return db.fetchOne("select 1 from MERGE_SERIES limit 1") != null
  }

  fun preview(id: String) = rebuild(db, id, true)

  private fun rebuild(
    tx: DSLContext,
    id: String,
    preview: Boolean,
    onComplete: (String) -> Unit = {},
  ): List<MergePreview> {
    val settings = tx.fetchOne("select MERGE_DUPLICATE_SERIES, MERGE_SOURCE_PRIORITY, MERGE_SERIES_RULES, NAME from LIBRARY where ID = ?", id) ?: return emptyList()
    val priority = settings.get(1).toString().split(',').map { it.trim() }.filter { it.isNotEmpty() }
    val rules =
      settings.get(2).toString().lineSequence().filter { '=' in it }
        .associate { it.substringBefore('=').trim() to it.substringAfter('=').trim() }
    val previous = tx.fetch("select MEMBER from MERGE_SERIES where LIBRARY_ID = ? and MEMBER = ROOT_ID", id).map { it.get(0).toString() }.toSet()
    val winners = tx.fetch("select MEMBER from MERGE_BOOK where LIBRARY_ID = ? and MEMBER = WINNER", id).map { it.get(0).toString() }.toSet()
    if (!preview) {
      tx.execute("delete from MERGE_BOOK where LIBRARY_ID = ?", id)
      tx.execute("delete from MERGE_SERIES where LIBRARY_ID = ?", id)
      if (settings.get(0, Boolean::class.java) != true) return emptyList()
    }

    val labels = tx.fetch(
      "select l.SERIES_ID, l.LABEL from SERIES_METADATA_SHARING l join SERIES s on s.ID=l.SERIES_ID where s.LIBRARY_ID=?",
      id,
    ).groupBy({ it.get(0).toString() }, { it.get(1).toString() })
    val editions = tx.fetch(
      """select s.ID, s.URL, d.TITLE, d.LANGUAGE, d.AGE_RATING, s.LAST_MODIFIED_DATE
         from SERIES s join SERIES_METADATA d on d.SERIES_ID=s.ID
         where s.LIBRARY_ID=? and s.DELETED_DATE is null and not s.ONESHOT""",
      id,
    ).map { row ->
      val member = row.get(0).toString()
      val path = runCatching { URI(row.get(1).toString()).path }.getOrNull().orEmpty()
      val source = path.trimEnd('/').substringBeforeLast('/', "").substringAfterLast('/')
      val title = row.get(2).toString()
      val rule = rules[member].orEmpty()
      val key = when {
        rule == "-" || source.isBlank() || title.isBlank() -> "exclude:$member"
        rule.isNotEmpty() -> "manual:$rule"
        else -> "title:" + normalizedTitle(title)
      }
      val language = sourceLanguage.find(source)?.groupValues?.get(1)?.lowercase()
      val group = listOf(key, language, row.get(3)?.toString()?.lowercase(), row.get(4), labels[member]?.toSet())
      Edition(member, title, source, row.get(5).toString(), priority.indexOf(source).takeIf { it >= 0 } ?: Int.MAX_VALUE, group)
    }
    val groups = editions.groupBy { it.group }.values.filter { group ->
      group.size > 1 && group.distinctBy { it.source }.size == group.size
    }
    val members = groups.flatten().associateBy { it.id }
    val copies = if (members.isEmpty()) emptyMap() else tx.fetch(
      """select b.ID, b.SERIES_ID, b.NAME, d.TITLE, d.NUMBER, b.NUMBER, d.NUMBER_LOCK, m.STATUS, b.DELETED_DATE
         from BOOK b join BOOK_METADATA d on d.BOOK_ID=b.ID left join MEDIA m on m.BOOK_ID=b.ID
         where b.LIBRARY_ID=?""",
      id,
    ).mapNotNull { row ->
      val edition = members[row.get(1).toString()] ?: return@mapNotNull null
      val book = row.get(0).toString()
      val ordinal = row.get(5).toString().toInt()
      val key = chapterKey(row.get(2).toString(), row.get(3).toString(), row.get(4).toString(), ordinal, row.get(6, Boolean::class.java) == true)
      ChapterCopy(book, edition, key, ordinal, row.get(7).toString() in setOf("ERROR", "UNSUPPORTED"), book in winners, row.get(8) != null)
    }.groupBy { it.edition.id }

    val result = mutableListOf<MergePreview>()
    val statements = mutableListOf<Query>()
    var visibleChapters = 0
    for (group in groups) {
      val root = group.minWith(compareBy<Edition>({ it.id !in previous }, { it.id }))
      val updated = group.maxOf { it.updated }
      val chapters = group.flatMap { copies[it.id].orEmpty() }.groupBy { it.key }.flatMap { (key, candidates) ->
        // Multiple copies within a single edition may be distinct parts.
        val live = candidates.filterNot { it.deleted }
        when {
          live.isEmpty() -> emptyList()
          key == null || live.distinctBy { it.edition.id }.size != live.size -> live.map { listOf(it) }
          // Keep progress from a trashed copy only for an unambiguous surviving chapter.
          else -> listOf(live + candidates.filter { it.deleted })
        }
      }.sortedWith(compareBy({ it.first().key?.volume }, { it.first().key?.number ?: it.first().ordinal.toBigDecimal() }, { it.first().key?.special }, { it.first().id }))
      visibleChapters += chapters.size
      for (edition in group) {
        result += MergePreview(edition.id, edition.title, edition.source, root.id, chapters.size)
        if (!preview) statements += tx.query("insert into MERGE_SERIES values (?, ?, ?, ?, ?)", edition.id, root.id, id, chapters.size, updated)
      }
      if (preview) continue
      chapters.forEachIndexed { index, candidates ->
        val winner = candidates.filterNot { it.deleted }.minWith(compareBy<ChapterCopy>({ it.failed }, { it.edition.rank }, { !it.previous }, { it.id }))
        for (copy in candidates) {
          statements += tx.query(
            "insert into MERGE_BOOK values (?, ?, ?, ?, ?, ?)",
            copy.id, winner.id, root.id, id, index + 1, copy.key?.takeIf { it.special.isEmpty() }?.number?.toPlainString(),
          )
        }
      }
    }
    statements.chunked(500).forEach { tx.batch(it).execute() }
    if (!preview) {
      val duplicates = copies.values.sumOf { books -> books.count { !it.deleted } } - visibleChapters
      onComplete(
        "Series merge and chapter deduplication complete for ${settings.get(3)}. " +
          "Source series merged: ${members.size}. Unified series: ${groups.size}. " +
          "Duplicate chapter copies hidden: $duplicates. Chapters in merged groups: $visibleChapters.",
      )
    }
    return result + editions.filter { it.id !in members }.map { MergePreview(it.id, it.title, it.source, it.id, 0) }
  }
}
