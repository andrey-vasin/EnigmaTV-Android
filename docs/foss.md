# OTT-Play FOSS settings and their E2 TV equivalents

Reference for playlist slots, category actions and the provider menu: open-ott-play/ottplay-foss at 93c54f1 (MIT). Selected interface labels are adapted from those catalogs. See [the license](../app/src/main/assets/ui/LICENSE.txt).

| FOSS | E2 TV |
|---|---|
| **Providers** | M3U/M3U8, Stalker, Xtream Codes and 34 named profiles. Most operators use a playlist URL or Xtream server and credentials. Live subscriptions have not been verified. |
| Parental control | Fresh install PIN 1234. To change it, turn protection off and save, then enable it, save and enter the new PIN twice. Existing codes survive an upgrade. |
| Channel up/down | FOSS plusProg / minusProg select the adjacent entry. A protected entry requires a PIN before the current index changes. Cancelling leaves the current channel selected. |
| M3U | 15 slots. Keys 1–6 select slots. Local files through Android document picker or app directory. Delete playlist clears the slot and its references after confirmation, keeping the original file. |
| Languages | System or manual. 15 menu languages including Russian and English. Some messages, voice commands, privacy text and skin content remain in the original language. |
| iLook lists ordered, grouped by topic or plain | Same, ordered by default |
| Edem/iLook shared list without a key, `http://server/iptv/KEY/channel/index.m3u8` | Same, with a bundled copy of the list |
| Stalker, VPortal/media library, Plex, torrents | Stalker live TV via a registered portal and MAC only. Other media types are outside this version. |
| **Interface** mode, theme and colors | Enigma2 skins |
| Font size in percent | 70–130% in steps of 10% |
| Interface transparency | Window background follows the skin, darkens it or switches to black |
| Audio and subtitle languages | Yes |
| Subtitle font, color and outline | Size follows the general font size. Other settings are unavailable. |
| Black screen during channel changes | Yes |
| Picture in picture | No. Some boxes lack a second decoder. |
| Time zone | System or fixed UTC offset (−12:00 to +14:00). The clock, info bar, guide and seek preview use the same zone. Provider guide correction is separate. |
| Permanent clock | Optional in live and archive playback, including seeking. Use the remote to set position, size, colour and shadow. |
| Sleep timer | Yes |
| Volume step | No. The TV controls volume. |
| **Info panel** duration and display on channel change, program change and seek | Yes |
| Sliding panel and thumbnails | No. The skin determines appearance. |
| **Lists** row count | Yes. Fewer rows give a larger font. |
| Keep video full size, scrollbar | Yes |
| Row spacing, left/right placement, separators | Defined by the skin |
| **Channel list** number, program, progress and archive | Yes |
| Icons off / 1x1 / 3x4 | Off / square / wide |
| Preview off / always / on OK | Yes |
| All and Favorites categories | Shared favorite references across sources. Tuning a foreign favorite switches to its source. Its guide becomes available after switching. |
| Provider categories | Open tools with 0, Yellow, Menu or long OK. Keys 1/7 move, 3 creates, 6 renames, 9 copies and 8 asks for confirmation before removing. Provider categories can be restored. |
| Sort order | Provider order or alphabetical |
| Custom categories with channel addition, removal and reordering | Yes, long-press OK in the list |
| Remove channels from provider list, multiple favorites lists | No |
| **Buttons** for arrows while watching, color keys, Back and OK in archive | Yes |
| ◄ ► in lists | dune-php by default. An explicit selection survives skin changes and upgrades. Tile grids use a long press for categories and guide. |
| Remote without color or number keys | Yes, by default |
| Joystick | Yes, on Back |
| Live playback | Android and LG share the same defaults. ◄ opens the menu, ► toggles channel information, OK opens the list and ▲▼ change channels. Explicit key assignments take precedence. In a regular list ► opens the guide, ◄ the categories and another ◄ the menu. |
| Archive playback compared with [FOSS 1.1.61](https://github.com/open-ott-play/ottplay-foss/blob/v1.1.61/src/key-handler/index.ts#L1023-L1029) | Enigma TV uses all four arrows for direct seeking in recordings. Left/right default to −10/+10 seconds and down/up to −60/+60 seconds, including the first press. Live TV retains the configured arrow actions. OK confirms, Back cancels, inactivity applies after three seconds. |
| Settings | Back and ◄ return one level with selection preserved. In Enigma TV ► cycles values and OK opens the picker. |
| Seek step | ◄► and ▲▼. Number pairs 1/3, 4/6 and 7/9 seek by 15 seconds, 3 minutes and 10 minutes respectively. |
| **Archive** seek window, play from the beginning, channel recordings and next program | Yes |
| Resume archive playback after restart | No |
| Recordings without repeats | No |
| **Menu** item hiding | Yes |
| Channel and program search, reminders | Yes. Reminders work while the app is open. |
| Parental control and PIN | Classic PIN keypad, timed access, adult channel detection and per-channel overrides (4 or Right in channel actions), settings and provider guards. Existing hidden channels remain hidden until protection is changed. |
| Player type and buffer | Hardware or software decoder and buffer |
| Settings export and import | Local EnigmaTV JSON v2. Excludes accounts, playlist and guide URLs, PIN, adult lock settings, session data and stream caches. No direct import of FOSS backups. |
| Backup stream URLs | No |
| Remote management and diagnostics | No |
