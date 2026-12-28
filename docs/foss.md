# OTT-Play FOSS settings and their E2 TV equivalents

Based on open-ott-play/ottplay-foss source code (MIT), 2026-12-07.

| FOSS | E2 TV |
|---|---|
| **Providers** — 52, about 30 using M3U or Xtream | M3U, iLook/Edem with a key, Xtream. Use an M3U link for the others. |
| iLook lists ordered, grouped by topic or plain | Same, ordered by default |
| Edem/iLook shared list without a key, `http://server/iptv/KEY/channel/index.m3u8` | Same, with a bundled copy of the list |
| Stalker, VPortal/media library, Plex, torrents | No |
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
| All and Favorites categories | Yes |
| Sort order | Provider order or alphabetical |
| Custom categories with channel addition, removal and reordering | Yes, long-press OK in the list |
| Remove channels from provider list, multiple favorites lists | No |
| **Buttons** for arrows while watching, color keys, Back and OK in archive | Yes |
| ◄ ► in lists for paging or dune-php | Paging or groups and guide |
| Remote without color or number keys | Yes, by default |
| Joystick | Yes, on Back |
| While watching, OK opens the list and ▲▼ change channels. In the list, ► opens the guide, ◄ the categories and another ◄ the menu. | Same |
| Seek step | ◄► and ▲▼. Number pairs 1/3, 4/6 and 7/9 seek by 15 seconds, 3 minutes and 10 minutes respectively. |
| **Archive** seek window, play from the beginning, channel recordings and next program | Yes |
| Resume archive playback after restart | No |
| Recordings without repeats | No |
| **Menu** item hiding | Yes |
| Channel and program search, reminders | Yes. Reminders work while the app is open. |
| Parental control and PIN | Yes, for adult groups |
| Player type and buffer | Hardware or software decoder and buffer |
| Settings export and import | No |
| Backup stream URLs | No |
| Remote management and diagnostics | No |
