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
