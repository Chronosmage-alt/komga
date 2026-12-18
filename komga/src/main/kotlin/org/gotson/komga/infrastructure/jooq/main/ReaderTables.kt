package org.gotson.komga.infrastructure.jooq.main

import org.gotson.komga.jooq.main.Tables
import org.jooq.DSLContext
import org.jooq.Table
import org.jooq.impl.DSL

// Alias each derived table back to its physical name so existing jOOQ filters,
// pagination, sorting, and record mappers all see the same catalog.
internal class ReaderTables(
  private val db: DSLContext,
  private val merged: Boolean = MergedCatalog(db).refresh(),
) {
  private fun project(
    table: Table<*>,
    joins: String,
    vararg overrides: Pair<String, String>,
  ): Table<*> {
    if (!merged) return table
    val expressions = overrides.toMap()
    val fields = table.fields().joinToString { field ->
      expressions[field.name]?.let { "$it as \"${field.name}\"" } ?: "p.\"${field.name}\""
    }
    return DSL.table("(select $fields from ${table.name} p $joins)").`as`(table.name)
  }

  val series by lazy {
    project(
      Tables.SERIES,
      "left join MERGE_SERIES x on x.MEMBER=p.ID where x.MEMBER is null or x.ROOT_ID=p.ID",
      "BOOK_COUNT" to "coalesce(x.CHAPTERS,p.BOOK_COUNT)",
      "LAST_MODIFIED_DATE" to "coalesce(x.UPDATED,p.LAST_MODIFIED_DATE)",
    )
  }

  val books by lazy {
    project(
      Tables.BOOK,
      """left join MERGE_BOOK x on x.MEMBER=p.ID
         where x.WINNER=p.ID or (x.MEMBER is null and
         (p.DELETED_DATE is null or p.SERIES_ID not in (select MEMBER from MERGE_SERIES)))""",
      "SERIES_ID" to "coalesce(x.ROOT_ID,p.SERIES_ID)",
      "NUMBER" to "coalesce(x.POSITION,p.NUMBER)",
    )
  }

  val metadata by lazy {
    project(
      Tables.BOOK_METADATA,
      "left join MERGE_BOOK x on x.MEMBER=p.BOOK_ID",
      "NUMBER_SORT" to "coalesce(x.POSITION,p.NUMBER_SORT)",
      "NUMBER" to "coalesce(x.DISPLAY_NUMBER,p.NUMBER)",
    )
  }

  val progress by lazy {
    project(
      Tables.READ_PROGRESS,
      """left join MERGE_BOOK b on b.MEMBER=p.BOOK_ID
         left join MERGE_PROGRESS x on x.BOOK_ID=p.BOOK_ID and x.USER_ID=p.USER_ID
         where b.MEMBER is null or x.WINNER is not null""",
      "BOOK_ID" to "coalesce(x.WINNER,p.BOOK_ID)",
    )
  }
  val seriesProgress: Table<*> =
    if (merged) DSL.table("MERGE_SERIES_PROGRESS").`as`(Tables.READ_PROGRESS_SERIES.name) else Tables.READ_PROGRESS_SERIES

  fun collection(alias: Table<*>): Table<*> =
    if (!merged) alias else
      DSL.table(
        """(select c.COLLECTION_ID, coalesce(x.ROOT_ID,c.SERIES_ID) as SERIES_ID, min(c.NUMBER) as NUMBER
           from COLLECTION_SERIES c left join MERGE_SERIES x on x.MEMBER=c.SERIES_ID
           group by c.COLLECTION_ID, coalesce(x.ROOT_ID,c.SERIES_ID))""",
      ).`as`(alias.name)

  fun seriesIds(ids: List<String>?) = resolve(ids, "MERGE_SERIES", "ROOT_ID")

  fun bookIds(ids: List<String>?) = resolve(ids, "MERGE_BOOK", "WINNER")

  private fun resolve(
    ids: List<String>?,
    table: String,
    column: String,
  ): List<String>? {
    if (!merged || ids.isNullOrEmpty()) return ids
    val mapping = ids.distinct().chunked(500).flatMap { chunk ->
      db.fetch("select MEMBER, $column from $table where MEMBER in (${chunk.joinToString { "?" }})", *chunk.toTypedArray())
    }.associate { it.get(0).toString() to it.get(1).toString() }
    return ids.map { mapping[it] ?: it }.distinct()
  }
}
