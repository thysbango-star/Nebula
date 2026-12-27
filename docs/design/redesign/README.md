# Nebula redesign (December 2026)

The Rovian signature look for Nebula: warm white (near-black in dark mode), electric blue, Liquid Glass and
rounded everything. Seven phone screens, each in light and dark:

| Screen | What it shows |
|---|---|
| Home | The Chat, Tasks and Files switch, the breathing blue orb, four quick starts and the glass ask bar with Talk |
| Chat | Your request, a live task card with checked steps, and a message waiting for your OK |
| Live | Voice mode: the orb pulsing while it listens, captions, mute, type and end |
| Tasks | Filters (All, In progress, Needs you, Done) and task cards with status chips and progress |
| Task | One task's steps: tick, spinner or empty ring |
| Files | Documents in a grid, filtered by Word, Excel, Slides and PDF |
| Settings | Grouped glass lists: AI keys, voice, phone features and more |

The live canvas, where you can press Play and tap through, is
https://claude.ai/artifact/22TWkJLpXPLZ7jfamCrMTy

These files are the canvas's own source (Design Component pages, `canvas.json` lays them out). They render
inside the canvas, which supplies `support.js` and the uploaded Nebula logo; opened on their own they won't.
Words in [brackets] stand for real names, files and times.

The app code that follows this design is in `app/src/main/java/com/nebula/assistant/ui/app/` (theme in
`AppTheme.kt`, glass, orb, ask bar and chips in `Components.kt`).
