# TeleVault native music player: build spec

## Task and rules
- Add this player to the existing TeleVault Kotlin app. First read the project, then reuse its UI toolkit, theme system, playback service and storage.
- The `mockup/project/*.dc.html` files are the visual source of truth. 390×844 canvas, 1 px = 1 dp, text px = sp. Copy sizes, spacing, radii, icons and font weights from their inline styles. Font: Manrope (500, 600, 800).
- No neumorphism, no shadows. Do not change unrelated screens.
- Mockup text, song names and covers are samples. Use real library data.
- Respect system bars with insets instead of the mockup's fixed top padding. On short screens, shrink the artwork first; scroll rather than clip.

## Theme tokens (follow the app's selected theme, switch instantly)
| Token | Soft Light | Midnight Dim | Pure Black |
|---|---|---|---|
| background | #EFF2F6 | #1C1F26 | #000000 |
| surface | #FFFFFF | #23262F | #131416 |
| divider | #DDE1E7 | #2D313B | #222326 |
| text | #1D1E22 | #E9EDF3 | #E9EDF3 |
| muted | #55585F | #A9B1BF | #A9B1BF |
| accent text | #1565C0 | #6FB0FF | #6FB0FF |

Accent fill #4F97E8 with #10151D content in all themes.

## Library screen
- Header: back, "Music / TeleVault", rescan, multi-select, add.
- Search: filters title, artist and album as you type (150 ms debounce), with a clear button.
- Chips in this order: Recent, Title, Favorites, Most played. Selection is remembered. Scroll horizontally if they don't fit.
- Song count and Shuffle all. Rows: cover, title, artist · format · duration, options (play next, add to queue, favorite, delete with confirmation).
- Tap a row to play the visible list from that song. Highlight the current song.
- Mini player: cover, title, artist, play/pause, next. Tap opens Now Playing. Hidden when nothing is loaded.
- Empty, scanning, no-result and permission-denied states each show a short message and an action.

## Now Playing screen
- Header: back, position in queue, favorite, download, more.
- Album art 260 dp, radius 22, with a 240 dp record behind it. The record turns once per 12 s only while audio plays, and resumes from the same angle.
- Long titles: max 2 lines, then ellipsis.
- Controls: repeat (off, all, one, each visibly different), previous (restarts the song if past 3 s), play/pause, next, equalizer.
- Bottom: Queue and AI Pick For Me (keep the existing AI logic).
- Download: show not downloaded, progress and downloaded; works with TeleVault cloud storage.

## Flight-path progress bar (draw on a Canvas, 350×72 units, scale to width)
- Full path: `M22 40 C66 4 100 10 130 36 C160 62 190 66 220 38 S286 6 318 30`
- Use PathMeasure: distance = length × position / duration. Played part: 4 dp solid gradient plus 10 dp glow at 22% alpha. Remaining: 3 dp, dash 1/8, #687084 (#8A8F99 in light).
- Plane: centered on the path at that distance, rotated to the tangent. Two halves: `M-11 -13 L18 0 L-4 0 Z` and `M-11 13 L18 0 L-4 0 Z` (white and #B9D6FA; #1D1E22 and #55585F in light). Glow circle radius 18, 16% alpha.
- Cloud drawn over the path start: `M8 47h19a6 6 0 001-12 9 9 0 00-17-2 7 7 0 00-3 14z`. End marker: ring r8 and dot r3 at (325,33).
- Seek by tap or drag, touch height 48 dp or more. While dragging, show the dragged time and ignore player updates; seek on release.
- Elapsed and total time below.

## Album art colors
- androidx.palette, off the main thread, cached per track. Cloud, trail, glow and end ring use vibrant and light vibrant colors. Animate changes over 300 ms.
- No art or unusable contrast (under 3:1 against background): use #4F97E8 and #F59A3C, darkened in light theme if needed.

## Queue sheet
- Bottom sheet "Up next": current song, upcoming list, move (up button and drag handle), remove, Clear (upcoming only, with Undo), close by button, swipe or back.
- Edit the real player playlist (with Media3: moveMediaItem, removeMediaItems), never a UI-only copy. Show an empty state.
- Queue, current song and position survive app restart.

## Playback and smoothness
- One player in a foreground media service (Media3 if the app has none): notification and lock-screen controls, audio focus, pause on headphone unplug, Bluetooth buttons.
- Lazy lists with stable keys; scan, images and Palette off the main thread; cache covers. Update only the progress bar each frame, not the whole screen.
- Press feedback on every button, 200–300 ms screen and sheet transitions, honor the system's reduced animation setting. Touch targets 48 dp; content descriptions on icon buttons.

## Done when
1. All three themes match the mockup side by side.
2. Every control above works, including with the screen locked and after rotation and restart.
3. Queue edits change what actually plays next.
4. The plane matches real position through seek, pause and track change.
5. Smooth scrolling with 3,000+ songs on a real device in a release build.
6. Report any item not implemented or not tested. Do not fake a function.
