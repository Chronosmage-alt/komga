package org.gotson.komga.infrastructure.jooq.main

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class ChapterMatchingTest {
  private fun key(name: String) = chapterKey(name, name, "1", 1, false)

  @Test
  fun `normalize without dropping qualifiers`() {
    assertThat(normalizedTitle("  ＳＡＧＡ   II ")).isEqualTo("saga ii")
    assertThat(normalizedTitle("Saga II")).isNotEqualTo(normalizedTitle("Saga"))
  }

  @Test
  fun `compare decimals and volume numbers exactly`() {
    assertThat(key("Vol. 2 Chapter 001.50")).isNotNull().isEqualTo(key("v2 Ch. 1.5"))
    assertThat(key("Vol 1 Ch 2")).isNotEqualTo(key("Vol 2 Ch 2"))
    assertThat(key("Chapter 1 Special")).isNotEqualTo(key("Chapter 1"))
    assertThat(key("Chapter 1.01")).isNotEqualTo(key("Chapter 1.1"))
    assertThat(chapterKey("other", "unknown", "15.5", 2, false)).isEqualTo(key("15.5"))
  }

  @Test
  fun `preserve ambiguous chapters and generated ordinals`() {
    listOf("Extra", "Chapter 1-3", "Chapter 1 Part 2", "unknown", "Chapter 2 and Ch 3").forEach {
      assertThat(key(it)).isNull()
    }
    assertThat(chapterKey("Chapter 2", "Chapter 3", "2", 2, false)).isNull()
  }
}
