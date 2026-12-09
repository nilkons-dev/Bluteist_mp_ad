/**
 * The picture a song, playlist or album shows while it has none: a dark sleeve with a faint record behind a music
 * note drawn large and dead-centre. It fills whatever box it is put in (a 46 dp row cover and the full-screen player
 * alike) and scales its note with the box, so it never reads as a tiny glyph lost in an empty square.
 * The note's box is cropped tight to the glyph (x 8–15, y 4–19.7 of Spotify's 24-unit note) plus an even margin, so
 * centring the box centres the note.
 */
export function CoverPlaceholder({ className = "" }: { className?: string }) {
  return (
    <span aria-hidden className={`cover-ph ${className}`}>
      <svg className="cover-ph-note" viewBox="6.5 2.5 10 18.67" fill="currentColor">
        <path d="M15 4v12.167a3.5 3.5 0 1 1-3.5-3.5H13V4zm-2 10.667h-1.5a1.5 1.5 0 1 0 1.5 1.5z" />
      </svg>
    </span>
  );
}
