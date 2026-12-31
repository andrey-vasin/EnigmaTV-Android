# Android skin review for 1.2.0

## Before the release

1. Inspect the channel list first, with channel logos disabled, regular and wide. Check full-size video, the archive stripe or custom glyph, channel numbers, long names, the progress indicator, programme titles and scrolling.
2. Inspect the bottom information bar next. Check the channel logo, native signal icons, bitrate, clock and seconds, both programmes, pause and seek. Check every design at 70–130% and all four remote layouts at 100%.
3. **Pending after design approval** — recapture the skin picker previews and website screenshots for all 46 skins. Show the complete list and bottom bar with loaded logos and programme data. Use rights-cleared content and exclude credentials, personal settings and diagnostic overlays. Check the packaged previews after rebuilding. Do not publish the synthetic test frames.

## Layout contract

WindowInput dispatches common list commands. ChannelWindows, GuideWindows, Controls and Watch own the actual actions. Channel move mode gets the first chance at arrows. Geometry only overrides arrow navigation in a grid. Existing remote and preview preferences survive a skin change.

A ChannelSelection list widget declares progressPosition, archiveWidth and archiveColor. The afterName variant can adjust nameShare. The percentage layout uses the original row coordinates. Bar layouts split the remaining text area after numbering, archive and logo reservations. A missing archive leaves a gap so other columns stay aligned. Original Enigma2 width and colour hints do not determine the position on every receiver. These placements are Android design choices.

SkinStatus takes artwork only from the active InfoBar. Resolution and aspect use the decoded format and pixel aspect. The active audio codec must identify Dolby. A skin may declare an e2_badges rectangle if its space cannot be inferred. Individual nativeStatus panels keep their own widgets. No satellite-only light should be enabled by an IPTV connection.

The following table covers the standard channel list. A window means that the skin requests a smaller video rectangle. With the full-size option, the video remains behind the list. The default veil is 70% black. Explicit window opacity still takes precedence.

| Skin | Progress | Archive | Video | Playback bar |
| --- | --- | --- | --- | --- |
| BASIC-HD | End | Stripe | Full size | Skin geometry |
| BlackShadowSE_P | After name | Stripe | Window | Skin geometry |
| Blue-HD | End | Stripe | Window | Skin geometry |
| BrushedAlu-HD | End | Stripe | Window | Skin geometry |
| Crystal | Between columns | Custom | Window | Custom |
| Deck | Tile | Custom | Window | Custom |
| Default-FHD | Percent | Stripe | Full size | Native widgets |
| DMConcinnity-HD | End | Stripe | Full size | Explicit slot |
| dmm-HD | End | Stripe | Window | Skin geometry |
| DreamMM-HD | End | Stripe | Full size | Skin geometry |
| dreamTV-HD | Before name | Stripe | Full size | Skin geometry |
| Dreamy-FHD | End | Stripe | Full size | Skin geometry |
| dTV-HD-Reloaded | Before name | Stripe | Full size | Skin geometry |
| Elgato-HD | End | Stripe | Full size | Skin geometry |
| holo-black | End | Stripe | Full size | Skin geometry |
| holo-dark | End | Stripe | Full size | Skin geometry |
| Kerni-HD1R2 | End | Stripe | Window | Skin geometry |
| Magic-FHD | After name | Stripe | Window | Explicit slot |
| Magic-HD-Night | End | Stripe | Window | Skin geometry |
| MetrixHD | Before name | Stripe | Full size | Skin geometry |
| Mosaic | Tile | Custom | Window | Custom |
| MX_HD2 | Before name | Stripe | Window | Skin geometry |
| MX_HQ9W | After name | Stripe | Window | Skin geometry |
| MX_Slim-Line_NP | After name | Stripe | Full size | Skin geometry |
| MX_Titanium_C | After name | Stripe | Window | Skin geometry |
| OttPlay Classic | End | Stripe | Window | Custom |
| Pd1loi-HD-night | Before name | Stripe | Window | Skin geometry |
| PLi-FullHD | Before name | Stripe | Window | Skin geometry |
| PLi-FullNightHD | Before name | Stripe | Window | Skin geometry |
| PLi-HD | End | Stripe | Window | Skin geometry |
| PLi-HD-FullNight | End | Stripe | Window | Skin geometry |
| PLi-HD-Night | End | Stripe | Window | Skin geometry |
| PLi-HD1 | End | Stripe | Window | Skin geometry |
| Premiere | Programme below channel | Custom | Window | Custom |
| Red-HD | End | Stripe | Window | Explicit slot |
| SWAIN-HD | End | Stripe | Full size | Skin geometry |
| UltraViolet | End | Stripe | Window | Explicit slot |
| Vali.HD.atlantis | End | Stripe | Full size | Explicit slot |
| Vali.HD.nano | End | Stripe | Window | Explicit slot |
| ViX-Day-HD | End | Stripe | Window | Skin geometry |
| ViXBMC_1080_Bello | End | Stripe | Window | Skin geometry |
| ViXBMC_1080_Confluence | End | Stripe | Window | Skin geometry |
| YADS-HD | End | Stripe | Window | Explicit slot |
| YouViX-Blue | After name | Stripe | Full size | Explicit slot |
| YouViX-Green | After name | Stripe | Full size | Explicit slot |
| YouViX-Red | After name | Stripe | Full size | Explicit slot |
