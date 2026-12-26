# Native code calls FFmpeg by name
-keep class androidx.media3.decoder.ffmpeg.** { *; }
# Preserve names used by Sber SDK for TV services
-keep class ru.sberdevices.** { *; }
-dontwarn ru.sberdevices.**
