

NO DOUBLE CURSOR IN YOUR OWN MENUS (v1.0.34)
The mod draws its own arrow only to show the RECORDED cursor while a replay plays. It is no longer drawn (so no second cursor behind yours) in the
menus you open yourself: F8 menu while recording, F8 menu you open during a replay, cursor editor, item search, skins, export. A menu that the
replay opens by itself (the recorded F8) still shows the recorded cursor, because that is what was recorded.

RECORD THE MENUS TOO (v1.0.35)
Menu (Watch out on the title screen / F8) -> left column: "Record menus: ON/OFF" (default ON, saved in guirec/far.properties).
With it ON a recording starts as soon as the SINGLEPLAYER world list or the MULTIPLAYER server list opens (not only when the world loads):
every frame of the menu screens, your mouse, clicks and typing (server address...) are saved, then the join / loading, then the world.
If you go back to the title screen without joining, that half recording is deleted by itself.
Play / Export replay the menus first (the recorded clicks run on the real menus; the click on "Join Server" / "Play Selected World" does NOT
really connect or load a world, the replay brings its own). Edit (timeline editor) starts at the world and skips the menus.
Recordings made with menus have the file header GUIREC04 (older versions of the mod cannot open them).

v1.0.36: with "Record menus" ON the recording now starts on the TITLE screen (the one with the Singleplayer / Multiplayer buttons), not only in the world /
server list. Idle on the title screen for 8 s = it starts over, so the replay begins shortly before your first click. Opening the "Watch out" menu cancels it.
Careful: the recorded clicks run on the real menus in the replay, so do not change options / delete worlds / edit servers while a menu recording runs.

v1.0.37: "Start rec" / "Stop rec" button in the top right corner of the TITLE screen, the singleplayer world list and the multiplayer server list:
tap it and the recording starts RIGHT NOW (menus, joining, the world), even with Auto-record OFF. It is never thrown away by itself; press "Stop rec"
to end it (a recording that never joined anything is deleted).

v1.0.38: the title screen button is now "Start rec full" (top LEFT). Tap it, then go anywhere from the title screen (Options, Video settings, Singleplayer,
Multiplayer ...), join a world / server, play, leave: all of it is one recording. It ends when you leave the world (or press "Stop rec"). One world per
recording: to record another join, press "Start rec full" again. Do not open "Watch out" / "Skins" while it runs (opening "Watch out" ends the recording).

v1.0.39 (this replaces the earlier notes about "Record menus"):
- ONLY the "Start rec full" button (title screen, top left) records the menus. Without it nothing changes: the recording starts when you join a world
  (Auto-record, Start rec in Watch out), exactly like before.
- "Watch out" can be opened while a full recording runs (it does not stop it). Replays cannot be played / edited / exported meanwhile.
- In a replay, whatever you did inside the mod's own menus (Watch out, Skins, cursor editor) is not replayed.

v1.0.40: EXPORT FIX for big exports (long replays / high resolution / slow phone).
- A slow encoder is waited for as long as ffmpeg is alive (before: 60 s of waiting = "export failed"; the 10 min limit at the end is gone too).
- The video is written as fragmented mp4 while encoding, then copied (no re-encode) into a normal mp4. If ffmpeg is killed or space runs out,
  the part exported so far is kept and playable (status says STOPPED EARLY + reason) instead of everything being lost.
- Frame buffers are reused (much less memory / garbage per frame, 4K and long exports no longer run out of heap).
- Disk space is checked: below 200 MB the export stops cleanly and keeps the partial video. Final copy is skipped if there is no room for it.
- Mux / remux ffmpeg output goes to a file (cannot block), a screenshot that never returns cannot hang the end of the export.

v1.0.41: EXPORT TIMING FIX (120 / 240 fps).
- Game timer is now exact (fractional ms). Before, the export clock was rounded to whole ms: at 240 fps the frames got 4,4,4,4,4,5 ms, so the character /
  entities moved unevenly (stops and goes). 120 fps (8,8,9) hid it better. Now every frame is exactly 1/fps.
- Everything the game animates by the REAL clock now runs on the export clock: enchant glint on armor / items (was ~40x too fast), chat and sign
  cursor blink "_", boss bars, toasts, subtitles, world border, loading overlay, hearts. (new UtilTimeMixin: Util.getNanos / getMillis)
- Iris shader clock: if the shader mod reads the game clock it is left alone, otherwise the old measured fix still applies.
- During an export packets / movement are never throttled by a real-time budget any more: everything due in a frame is applied in THAT frame.

v1.0.42: SETTINGS RESTORE. Everything changed while a recording runs (video / sound / controls settings, FOV, GUI scale, keybinds, resource packs)
is put back as soon as the recording stops: the settings are exactly what they were when the recording started (new SettingsGuard).
On game exit only options.txt is restored. If nothing was changed nothing is reloaded.

v1.0.43: "Start rec full" is now a SESSION. Press it once: it keeps recording over any number of server / world joins and leaves until YOU press Stop rec.
Each world / server you leave finishes its own replay file (kept in guirec/replays), and a new recording (menus first, then the next join) starts
right away in a new file. Nothing is thrown away except a recording that never joined anything.

v1.0.44: "Start rec full" = ONE big file. Press it once: server joins / leaves / menus in between all go into the SAME .guirec file until you press Stop rec.
- Every new connection gets a marker in the file. The player (and the editor / export) rebuilds the world at each marker, so a file can hold server A,
  then server B, then a singleplayer world ... in one replay.
- The pause between two worlds (menus, connecting) is cut down to ~1.2 s on the timeline; a join that never got into a world is left out.
- Editor: delete / split work on that shortened timeline; a world that is cut away completely is removed from the file.
- Export: the loading of the next world is not part of the video, and sound stays in sync (holes are cut out of the audio timeline).
- This replaces the v1.0.43 behaviour (one file per world).

NO-FFMPEG BUILD (v1.0.44+nowm-noffmpeg): this jar has no ffmpeg inside (about 19 MB smaller). No watermark.
For the MP4 export it looks for ffmpeg in this order:
  1) .minecraft/guirec/ffmpeg_path.txt (one line: the path of ffmpeg, or of the folder that contains it)
  2) "ffmpeg" in PATH (PC: install ffmpeg and add it to PATH)
  3) ffmpeg / libffmpeg.so in the folders of PATH, LD_LIBRARY_PATH, java.library.path or in an environment variable with "ffmpeg" in its name
     (this is where the launcher's FFmpeg plugin app normally shows up on a phone)
  4) an installed FFmpeg plugin app under /data/app (Android)
  5) usual PC folders (/usr/bin, Homebrew, C:\ffmpeg\bin)
  6) the mod "LMC Recorder FFmpeg" (guirec_ffmpeg, Android arm64): put it in the mods folder next to this mod and nothing else is needed
Which one was used (or why none worked) is written to .minecraft/guirec/export_debug.log.

v1.0.45: SHARP EXPORT. Before, the game was rendered at the window size and ffmpeg stretched it to 1080p/1440p/4K (looked like 720p).
Now, during the export the game framebuffer is enlarged to the output size ("Sharp render (real resolution): ON" in the export menu), so
every pixel is real. Also: crf 20 -> 16, better RGB->YUV conversion (full chroma, bt709 tags), 4320p (8K) option added.
Only enlarges (never renders smaller than the window). Falls back to the old upscale path if the framebuffer cannot be resized (see export_debug.log, lines "true-res").

v1.0.47 (replaces the v1.0.46 notes):
- Recipe book: always closed when an inventory / crafting table opens in a replay (it shifts the whole window and the recorded clicks missed). Nothing is recorded for it any more.
- While a replay plays your keys change nothing except F7, which always leaves the replay (also with an inventory / chat / menu open).
  F8 is blocked while a replay plays (edit mode keeps it). The RECORDED F8 still plays back. Put "allowf8" in guirec/smooth.txt (e.g. "1 allowf8") to get your F8 menu back.
- Ender pearl outside the loaded area: the recorded camera stands still for the whole flight and then jumps (> 24 blocks, within 20 s after a right click).
  The replay flies the player from where the camera stopped (or from the throw) to the landing spot, taking EXACTLY the real flight time, with a thrown arc.
  Portals, /tp and respawns (no right click before) are not touched. "noglide" in guirec/smooth.txt turns it off. Untested guess.
- replay_debug.log: while a screen is open there is one extra "  cursor:" line per second (replay clock, recorded input time, cursor path, window sizes, recipe book, inventory leftPos).
- Edit mode: an F8 that was pressed in the RECORDING no longer closes / opens the editor; it plays back as the recorded menu. Only your own F8 toggles the editor.
- Editor: Save now writes ONE file into guirec/edited (shown in Replays menu under "List: EDITED"), never "part 2" files. Edited ones have Play / Edit / Export too.
  New button "Cut clip": Split at two points, put the playhead between them, Cut clip = that clip is deleted (only in the edited version, the original is never touched).
- Jumping forward in a replay is about 5x faster (fast-forward slices 25 ms -> 120 ms per frame; the picture stutters while it jumps).

v1.0.49: Clips button in the replay editor: text clips (17 fonts, 16 appear/disappear animations, 14 loop effects, colour, size, position, bold/italic/outline/box...) and Minecraft sound-effect clips. Saved next to the replay (.clips), kept when you Save to Edited, shown in the video and in the export.
Fonts in assets/guirec/font are personal-use only: delete that folder before publishing the jar anywhere.

v1.0.51: the freeze watchdog was removed (the fix was a guess). Instead: if the replay stands still for 3 s, guirec/stall_debug.log is written (state, packets around the stop, last 40 s of events). Send that file.

v1.0.52: a recorded server "transfer" / kick packet no longer opens a REAL connection during a replay (that was the freeze: crosshair + control after leaving a server). TransferGuardMixin + blockRealJoin while playing.

v1.0.53: a full recording is replayed from A to Z: leaving a server (the recorded Disconnect click no longer ends the replay), the singleplayer / multiplayer menus, rejoining. The pause between two worlds is no longer cut.

v1.0.54: after a recorded Disconnect the screen the recording showed (server list...) is opened, not the title screen; the "Stop rec" button looks as recorded during a replay.


v1.1.0: NEW LOOK FOR EVERY MENU ("night-city" theme).
- New toolkit (Ui, UiButton, UiSlider, UiScreen): animated synth-grid backdrop, glass panels, rounded cards, hot-pink -> orange accent, glow on hover,
  24 custom anti-aliased icons (assets/guirec/textures/gui/icon/<size>/*.png, 7 pixel sizes so they stay sharp at any GUI scale). All buttons / sliders of the mod use it.
- SKINS: every skin is now a CARD with a real 3D player model standing on a stage. It sways by itself and turns to look at your mouse when you hover it.
  Click a card = wear it (pink glow + tick). First card = your account skin, last card = "Add skin" (opens guirec/skins). Big preview of the worn skin on the
  right (drag it to turn it), Model Auto / Classic / Slim, Cape ON / OFF. The list scrolls with the mouse wheel or by dragging (phone).
  A skin file that cannot be loaded (not 64x64) shows a red "!" card with the reason instead of a silent error line.
- REPLAYS ("Watch out"): every recording is a CARD (clip thumbnail, date, size, age, NEW / EDITED tags) with Play / Edit / Export buttons.
  Live recording strip on top (pulsing REC light, packets / frames / MB, Stop rec), RECORDINGS / EDITED tabs, scrolling list.
  All the old settings (auto-record, far record, Sent / Loaded sliders, far entities, cursor size / style / editor, merge, skins) moved to the gear button = Settings screen.
- Export, Merge, Mods, Cursor editor, Item search, Clip editor and Replay editor use the new buttons / sliders too (the two editors stay see-through over the replay).

v1.1.1: BACK TO THE LIST. After "Save and Quit" the singleplayer world list opens, after leaving a server the server list (not the title screen).
Replay fix: the recorded world list / server list is shown again (screen names were compared with readable names that the real game does not use).

v1.1.2: a recorded "Create New World" click no longer creates a REAL world during a replay (the replay hung on the loading screen).

v1.1.3:
- SOUND FIX: sounds were never written into the recording. They are now (new recordings only). Music that STARTS while recording is saved too.
- "Game sound" and "Music" sliders (gear > Settings, and the Export screen): volume of replays and exported videos.
- Replay: chunks appear about 1 s after the world, even if they arrived late while recording.

26.3 port of v1.1.3: all of the above ported. Fixed: "Sharp render" export did nothing on 26.3 (Minecraft.resizeDisplay no longer exists).

v1.1.4: Export screen has "Ratio: 16:9 (PC)" (video in PC shape; the menu cursor stays on its buttons/slots).
