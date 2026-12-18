# Cross-source manga libraries

## Setup

1. Stop Komga and back up the entire configuration volume before first use. Keep the original image tag with that backup.
2. Start the fork with the existing /config volume and the same container paths for your downloads. Run only one server against a database. Mount /data read-only for Komga and leave Suwayomi's own mount writable. Disable file conversion and extension repair in Komga. Leave automatic trash emptying off if sources can disappear temporarily.
3. Use one library rooted at /data. Each series should be a folder directly inside a source folder, for example /data/MangaFire (EN)/Saga/ and /data/Comix (EN)/Saga/. Let the first scan and metadata imports finish.
4. Edit the library and open Scanner. **Preview saved matches and series IDs** opens an administrator-only JSON list using saved settings, even before enabling. Matching rows share a canonicalId. Unmatched rows have their own ID and a preview chapter count of zero.
5. Enable **Merge duplicate series across folders**, save, and reload the library. The default is off. Subsequent normal scans pick up downloads. If the source preserves directory timestamps, use Komga's existing modified-time or deep scan options.

### Preferences and corrections

The optional source list uses exact parent folder names in descending preference, for example `MangaFire (EN), Comix (EN), Kagane (EN)`. With no preference, the previous winner stays selected while available. Ties initially favor the oldest sortable Komga ID. An error or unsupported media record loses to a usable copy.

Use the IDs in the preview to enter one manual rule per line. Assign the same group name to every edition you want to combine. Use a single minus sign to exclude an edition from all matching. For example,

```text
01ABC=saga
01DEF=saga
01GHI=-
```

Remove a rule to restore automatic matching. Save before reopening the preview. Group names are case sensitive. Manual rules do not bypass the source, language or content restriction checks. If a series is permanently removed and recreated with another ID, update its rule.

The library creation and update APIs accept `mergeDuplicateSeries` (boolean), `mergeSourcePriority` (string) and `mergeSeriesRules` (multiline string). Administrators can GET `/api/v1/libraries/{libraryId}/merge-preview`. The preview doesn't change the catalog.

After the first catalog request that rebuilds a changed library, look for `Series merge and chapter deduplication complete` in the server log. Counts describe the current merged groups only. They exclude trashed copies and are not changes since the previous scan. Previews and unchanged scans do not produce this line.

## Matching and reading

* Matching is local to a library. It uses the current series metadata title, initially the folder name, with Unicode NFKC normalization, lowercasing and whitespace folding. Punctuation, sequel numbers and subtitles stay significant. An exact title can still collide. Exclude unrelated editions manually.
* One-shots are skipped. Each source must be distinct. Metadata language, source language suffix such as (EN), age rating and sharing labels must agree, including missing values. This can keep otherwise valid matches separate.
* Chapter evidence comes from filename stems, book titles and metadata numbers. Plain numbers and explicit labels such as Ch. 12.50 and Chapter 12.5 compare numerically. An unlocked number equal to the folder ordinal is ignored as independent evidence. Explicit volumes partition numbering. A missing volume is separate from a known volume. Special labels are significant. Unnumbered extras, ranges, conflicting hints and repeated numbers within one source stay separate. No OCR or page comparison is performed.
* Reading order uses volume and chapter, with the original ordinal as a fallback. The projected numberSort is a position, so it can change when gaps fill. The display number retains decimals. The canonical series supplies the description, cover and aggregated metadata. Existing book IDs still serve the files. When a canonical folder disappears, the series ID can change.
* The REST and OPDS catalog queries, search, sibling navigation, On Deck and Mihon series progress use the projected catalog. Explicit read lists, physical maintenance operations, bookmarks, file URLs and metadata edits retain physical identities. Sync snapshots and clients that cache IDs can differ from the live catalog. Refresh client libraries after changing groups. Use the canonical ID for series book lists.
* While duplicate copies are present, the most recently modified progress per user is shown. Marking a chapter unread explicitly clears that user's progress for its current copies. Page numbers and locators may differ between translations. Progress tied to a removed file is not guaranteed to carry over. Normal trash deletion still applies.

## Database and rollback

Flyway adds three library columns, disposable mapping tables, invalidation triggers and progress views. No scanner ownership or file paths are changed. A reader query after relevant changes refreshes dirty libraries in a write transaction. On large libraries this may delay the first request, especially during a scan. Disable the setting and reload to return to the individual series. This retains the fork schema. To revert to an earlier upstream image, restore the matching pre-upgrade backup while stopped. Do not point an older release at a newer Flyway database without checking compatibility.

## Docker

Enable Actions in the fork and allow its GitHub token to write packages. Run **Fork Docker image** manually or push to dev, main or master. The workflow builds both interfaces in parallel, reuses unchanged frontend builds, runs selected Linux backend tests and packages the upstream Docker template for linux/amd64 (UGREEN DXP4800 Pro). It publishes `ghcr.io/<lowercase-owner>/<lowercase-repo>:sha-<full-commit>`. The dev branch updates `ghcr.io/chronosmage-alt/komga:dev`. Only the default branch updates latest. Sign in to GHCR for a private package.

Replace just the image in your existing Compose service. Keep the same user, port 25600, environment and mounts. A minimal example follows.

```yaml
services:
  komga:
    image: ghcr.io/your-account/komga:sha-REPLACE_WITH_FULL_COMMIT
    ports:
      - "25600:25600"
    volumes:
      - ./config:/config
      - /path/to/suwayomi/downloads:/data:ro
```

For local verification use Java 21 and run `./gradlew :komga:test --tests '*ChapterMatchingTest' --tests '*SeriesDtoDaoTest' --tests '*BookDtoDaoTest'`.
