# Maintenance Camera — SPEC

Before / Work / After photos per job, rows = lines of the weekly report (PDF or Word), offline.

## Decisions
- Row and column live in the file name: `<job> - <Stage> NN.jpg` in `Pictures/Maintenance/<Area>/`. Files are the source of truth; the job list is rebuilt from them.
- Moving a photo or a row = renaming files (`renamePhotos`, two steps through temporary names so swaps never collide; on failure the temporary names are put back). Files of another install ask Android for write permission once (`createWriteRequest`).
- Drag: hold a photo ~0.4 s, then move; a quick swipe scrolls. Dropping on a full box swaps the two photos.
- Row menu (tap the row number): move up / down, insert an empty row above, delete the row (its photos are deleted after a confirm, rows below move up).
- Empty box: tap = camera (one tap stays the main action), 🖼 in the corner = gallery photo into exactly that box. "Add from gallery" under the rows fills a whole column.
- Photos are shrunk to ~200 KB; at 10 MB a job continues in "<job> part 2" (VMA attachment limit).
- After each shot: own review screen ↺ Retake · ✂ Crop · ✓ OK (the system camera's own confirm screen cannot be changed). Crop = corner/edge handles, rule-of-thirds grid, rotate 90°, Free / 3:4 / 4:3 / 1:1, Reset. The cropped JPEG overwrites the same file (same row/column), then is shrunk to ~200 KB. Switch: ⚙ → Review & crop after each photo. Any saved photo: tap → ✂ Crop / rotate.
- Wide RESULT row: one horizontal photo across the whole row for the overall result, file `<job> - Result NN.jpg`. A row is wide when it holds a Result photo, or is listed in the job's `wide` rows and has no Before/Work/After photo. Row moves/insert/delete carry the `wide` list along. Row menu switches a row between 3 photos and one wide photo (a single photo goes along; Result → Work when going back). In the report the photo spans all three columns (4th cell of the row in the build spec).
- Report "Photo size": Same size (default) cuts the middle of each photo to 3:4 (Before/Work/After) or 4:3 (Result) only inside the report, so every frame is equal; Original shape keeps each photo's own proportions. Photos on the phone are never changed.
- Row drag: hold a row number ~0.4 s and drag it up/down; the row takes the place of the row under the finger, rows in between shift by one (renames + `wide` list carried along). A tap on the number still opens the row menu.
- Delete job (⋯ → Delete job): confirm sheet shows the job and the photo count; Cancel is the first (blue) button, "Archive instead" is offered; then all its photos are deleted (`deletePhotos`, Android asks for files of another install) and the job is removed.
- White photo fix: after the camera returns, the app waits until the file stops growing and decodes completely before shrinking (some camera apps keep writing after RESULT_OK). Thumbnails wait while a photo is being written; a flat white/grey system thumbnail is replaced by decoding the photo itself; an empty thumbnail is retried. The screen is not redrawn on resume while a shot is being saved.
- Backup (⚙): Export = one .zip in Download/Maintenance (backup.json with the whole state + photos/<area>/<file>.jpg). Import = ACTION_OPEN_DOCUMENT, photos written into Pictures/Maintenance (so they belong to this install: move/crop work even on Android 10), same folder+name skipped, nothing deleted; job list merged (full job text, rows, areas; local items kept).
