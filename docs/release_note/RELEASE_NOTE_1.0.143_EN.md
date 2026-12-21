# Release Note - v1.0.143

## [1.0.143] - 2026-12-21

Written: 2026-12-21 23:55 KST

This release makes the notes column in the test execution table easier to read. Notes that contain images now show an icon instead of the image address, and long notes are no longer cut off with an ellipsis; they scroll inside the cell so you can read them to the end.

### Highlights

#### Notes column in the test execution table

- Markdown images (`![alt](url)`) and `<img>` tags in a note are shown as an image icon instead of the raw address. Hover over the icon to see the image description (alt). The image itself is not rendered in the table.
- Long notes are no longer truncated with `...`. They wrap up to three lines, and anything beyond that scrolls inside the cell.
- The copy button now copies text only, leaving images out. Blank lines and repeated spaces left where images were removed are tidied up, so pasting elsewhere no longer brings image addresses along.
- Notes that contain only images, with no text, do not show a copy button.
- The stored note is unchanged. Opening the note in the result entry dialog still shows its images as before.

### Upgrading

- No database schema changes.
- Only the UI changed, so updating the app image to 1.0.143 is enough. Keep rag-service at 1.0.14.

### Related PRs

- #261
