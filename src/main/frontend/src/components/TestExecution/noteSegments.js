// Splits execution notes into text and image segments so the table can show
// an icon in place of markdown images (![alt](url)) and <img> tags.
const IMAGE_PATTERN = /!\[([^\]]*)\]\([^)]*\)|<img\b[^>]*>/gi;
const ALT_ATTR_PATTERN = /\balt\s*=\s*(["'])(.*?)\1/i;

const imageAlt = (match, markdownAlt) => {
  if (markdownAlt !== undefined) return markdownAlt.trim();
  const altMatch = match.match(ALT_ATTR_PATTERN);
  return altMatch ? altMatch[2].trim() : "";
};

/**
 * @param {string | null | undefined} notes
 * @returns {{type: "text" | "image", value: string}[]}
 */
export const splitNoteSegments = (notes) => {
  if (!notes) return [];
  const segments = [];
  let lastIndex = 0;
  for (const match of notes.matchAll(IMAGE_PATTERN)) {
    if (match.index > lastIndex) {
      segments.push({
        type: "text",
        value: notes.slice(lastIndex, match.index),
      });
    }
    segments.push({ type: "image", value: imageAlt(match[0], match[1]) });
    lastIndex = match.index + match[0].length;
  }
  if (lastIndex < notes.length) {
    segments.push({ type: "text", value: notes.slice(lastIndex) });
  }
  return segments;
};

/**
 * Text-only copy of notes: images are dropped, and the blank lines and
 * spaces they leave behind are tidied up.
 * @param {string | null | undefined} notes
 * @returns {string}
 */
export const notesTextOnly = (notes) =>
  splitNoteSegments(notes)
    .filter((segment) => segment.type === "text")
    .map((segment) => segment.value)
    .join("")
    .split("\n")
    .map((line) => line.replace(/[ \t]{2,}/g, " ").trim())
    .join("\n")
    .replace(/\n{3,}/g, "\n\n")
    .trim();
