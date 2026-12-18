package org.gotson.komga.interfaces.api.rest

import org.gotson.komga.infrastructure.jooq.main.MergedCatalog
import org.jooq.DSLContext
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RestController

@RestController
class MergePreviewController(private val dsl: DSLContext) {
  @PreAuthorize("hasRole('ADMIN')")
  @GetMapping("api/v1/libraries/{libraryId}/merge-preview")
  fun preview(
    @PathVariable("libraryId") libraryId: String,
  ) = MergedCatalog(dsl).preview(libraryId)
}
