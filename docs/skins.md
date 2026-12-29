# Skin sources

Most Enigma2 skins were converted by `tools/skins.py`. The tool keeps the windows and images the app uses and scales 720p to 1080p.

| Source | Skins |
|---|---|
| [Dreambox OS, Enigma2 4.5.1r11](https://feed.newnigma2.to/daily/oe2.6/aarch64/) | Default-FHD, manually adapted from `Default-FHD/skin.xml` and `skin_default_1080.xml`. Original status icons, SVG artwork rendered to PNG. Resolution and bitrate replace satellite signal data. The double-D indicator follows the original multichannel flag. The selector shows the Enigma TV list and playback bar captured after the guide and logos loaded. |
| [BlackHole/skins](https://github.com/BlackHole/skins) | BlackShadowSE_P, MX_HQ9W, MX_Slim-Line_NP, MX_Titanium_C |
| [BlackPole/bp-skin-MX-HD2-OpenPli](https://github.com/BlackPole/bp-skin-MX-HD2-OpenPli) | MX_HD2 |
| [littlesat/skin-PLiHD](https://github.com/littlesat/skin-PLiHD), [PLi-HD-FullNight](https://github.com/littlesat/PLi-HD-FullNight) | PLi-HD, PLi-HD1, PLi-FullHD, PLi-FullNightHD, PLi-HD-FullNight |
| [PD1LOI/Pd1loi-HD-night](https://github.com/PD1LOI/Pd1loi-HD-night) | Pd1loi-HD-night |
| [opendreambox/enigma2-skins](https://github.com/opendreambox/enigma2-skins) | BASIC-HD, BrushedAlu-HD, DMConcinnity-HD, dmm-HD, DreamMM-HD, dreamTV-HD, Dreamy-FHD, dTV-HD-Reloaded, Elgato-HD, holo-black, holo-dark, Kerni-HD1R2, SWAIN-HD, UltraViolet, Vali.HD.atlantis, Vali.HD.nano, YADS-HD |
| [OpenViX/skins](https://github.com/OpenViX/skins) | Blue-HD, Red-HD, Magic-FHD, Magic-HD-Night, PLi-HD-Night, ViX-Day-HD, ViXBMC_1080_Bello, ViXBMC_1080_Confluence, YouViX-Blue, YouViX-Green, YouViX-Red |
| [openatv/MetrixHD](https://github.com/openatv/MetrixHD) (also called MyMetrix) | MetrixHD — manual edits to skin.xml after `skins.py` changed the fonts and menu icon and removed the remote buttons and satellite |

Excluded in December 2026 were GlamourAuraFHD, Aglare, Halo, iSkin, CyberFHD, ProteusFHD and E2-DarkOS. They depend on custom Python converters and renderers. Without them the windows appear half empty.

Many skins have no stated license. Keep these for personal use and remove them or obtain permission from the authors before store publication.

Dreamy-FHD also needed manual changes after `skins.py` to remove the logo and NEXT label and shorten the date.
