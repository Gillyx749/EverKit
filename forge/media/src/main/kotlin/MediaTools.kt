package com.fileforge.media

import com.fileforge.core.*
import java.io.File
import java.util.Locale

val AUDIO = setOf("mp3", "wav", "flac", "aac", "m4a", "ogg", "opus", "aiff", "aif", "wma", "amr", "ac3", "mka", "oga", "m4b", "caf")
val VIDEO = setOf("mp4", "mkv", "mov", "avi", "webm", "mpeg", "mpg", "m4v", "ts", "mts", "m2ts", "3gp", "flv", "wmv", "ogv")
private val PIC = setOf("jpg", "jpeg", "png", "webp")

private val AFMT = ChoiceP("fmt", "Format", listOf("mp3" to "MP3", "m4a" to "M4A (AAC)", "wav" to "WAV", "flac" to "FLAC", "ogg" to "OGG Vorbis", "opus" to "OPUS", "aac" to "AAC (raw)", "aiff" to "AIFF", "alac" to "ALAC (in M4A)", "ac3" to "AC3"))
private val AFMT_SAME = AFMT.copy(options = listOf("same" to "Same as input") + AFMT.options, default = "same")
private val KBPS = ChoiceP("kbps", "Bitrate", listOf("320", "256", "192", "160", "128", "96", "64").map { it to "$it kbps" }, "192", "For MP3, AAC, OGG, OPUS and AC3")
private val RATE = ChoiceP("rate", "Sample rate", listOf("0" to "Keep", "48000" to "48 kHz", "44100" to "44.1 kHz", "32000" to "32 kHz", "22050" to "22.05 kHz", "16000" to "16 kHz"), advanced = true)
private val CH = ChoiceP("ch", "Channels", listOf("0" to "Keep", "2" to "Stereo", "1" to "Mono"), advanced = true)
private val BITS = ChoiceP("bits", "Bit depth", listOf("16" to "16-bit", "24" to "24-bit"), advanced = true, help = "WAV, FLAC, AIFF and ALAC")
private val VF = ChoiceP("vfmt", "Format", listOf("mp4" to "MP4", "mkv" to "MKV", "mov" to "MOV", "webm" to "WebM"))
private val SPEED = ChoiceP("speed", "Encoding speed", listOf("veryfast" to "Fast", "medium" to "Balanced (slower, smaller)", "ultrafast" to "Fastest (larger)"), advanced = true)

private fun add(id: String, name: String, c: Category, about: String, accepts: Set<String>, params: List<Param> = emptyList(), min: Int = 1, max: Int = 1, batch: Boolean = false, run: suspend ToolContext.() -> Unit) =
    Forge.add(ToolSpec(id, name, c, about, accepts, "ffmpeg", params, min, max, batch = batch, run = run))

internal fun Double.f() = String.format(Locale.ROOT, "%.3f", this)
private val ToolContext.stem get() = Names.stem(input.name)

/** Encoder arguments and extension for an audio format key. */
internal fun ToolContext.audio(fmt: String): Pair<List<String>, String> {
    val k = "${args.str("kbps").ifEmpty { "192" }}k"; val b24 = args.str("bits") == "24"
    val rate = args.str("rate").toIntOrNull() ?: 0
    val common = (if (rate > 0 && fmt != "opus") listOf("-ar", "$rate") else emptyList()) + (args.str("ch").toIntOrNull()?.takeIf { it > 0 }?.let { listOf("-ac", "$it") } ?: emptyList())
    return when (fmt) {
        "mp3" -> listOf("-c:a", "libmp3lame", "-b:a", k) to "mp3"
        "m4a", "m4b", "mp4", "mov" -> listOf("-c:a", "aac", "-b:a", k) to "m4a"
        "aac" -> listOf("-c:a", "aac", "-b:a", k) to "aac"
        "wav" -> listOf("-c:a", if (b24) "pcm_s24le" else "pcm_s16le") to "wav"
        "aiff", "aif" -> listOf("-c:a", if (b24) "pcm_s24be" else "pcm_s16be") to "aiff"
        "flac" -> listOf("-c:a", "flac", "-sample_fmt", if (b24) "s32" else "s16") to "flac"
        "ogg", "oga" -> listOf("-c:a", "libvorbis", "-b:a", k) to "ogg"
        "opus" -> listOf("-c:a", "libopus", "-b:a", k) to "opus"
        "alac" -> listOf("-c:a", "alac") to "m4a"
        "ac3" -> listOf("-c:a", "ac3", "-b:a", k) to "ac3"
        else -> { warn("${fmt.uppercase()} files cannot be written, so the result is MP3."); listOf("-c:a", "libmp3lame", "-b:a", k) to "mp3" }
    }.let { (a, e) -> (a + common) to e }
}
private fun ToolContext.fmt() = args.str("fmt").let { if (it == "same" || it.isEmpty()) Names.ext(input.name) else it }
/** Cover art is a video stream; only these containers accept it. */
private fun art(ext: String) = if (ext in setOf("mp3", "m4a", "flac")) listOf("-map", "0:v:disp:attached_pic?", "-c:v", "copy", "-disposition:v", "attached_pic") else emptyList()

private suspend fun ToolContext.needAudio(f: File = input) = FFmpegEngine.probe(f).also { if (it.audio.isEmpty()) fail("\"${f.name}\" has no audio track.") }
private suspend fun ToolContext.needVideo(f: File = input) = FFmpegEngine.probe(f).also { if (it.video.isEmpty()) fail("\"${f.name}\" has no video track.") }

private suspend fun ToolContext.expect(out: File, seconds: Double, tolerance: Double = 1.0) {
    val d = FFmpegEngine.probe(out).duration
    if (seconds > 0 && Math.abs(d - seconds) > tolerance + seconds * .03) fail("The result is ${d.f()} s long but should be ${seconds.f()} s, so it was not saved.")
}

/** An audio filter, re-encoded to the chosen format. */
private suspend fun ToolContext.filter(chain: String, suffix: String, seconds: (Double) -> Double = { it }) {
    val p = needAudio(); val (enc, ext) = audio(fmt()); val out = output("$stem $suffix", ext)
    ff("-i", input, "-map", "0:a:0", "-af", chain, enc, "-map_metadata", "0", out, seconds = seconds(p.duration)); if (p.duration > 0) expect(out, seconds(p.duration))
}

/** Quality settings for a video container. */
private fun ToolContext.video(ext: String, crf: Int, h265: Boolean = false): List<String> = when {
    ext == "webm" -> listOf("-c:v", "libvpx-vp9", "-crf", "${(crf + 8).coerceAtMost(63)}", "-b:v", "0", "-row-mt", "1", "-cpu-used", "5", "-deadline", "realtime", "-pix_fmt", "yuv420p", "-c:a", "libopus", "-b:a", "128k")
    else -> listOf("-c:v", if (h265) "libx265" else "libx264", "-crf", "$crf", "-preset", args.str("speed").ifEmpty { "veryfast" }, "-pix_fmt", "yuv420p") +
        (if (h265 && ext != "mkv") listOf("-tag:v", "hvc1") else emptyList()) + listOf("-c:a", "aac", "-b:a", "160k") + if (ext != "mkv") listOf("-movflags", "+faststart") else emptyList()
}
private const val EVEN = "scale=trunc(iw/2)*2:trunc(ih/2)*2"
private fun ToolContext.vext() = Names.ext(input.name).let { if (it in setOf("mp4", "mkv", "mov", "webm")) it else "mp4" }
private suspend fun ToolContext.vfilter(vf: String, suffix: String, af: String? = null, seconds: (Double) -> Double = { it }) {
    val p = needVideo(); val e = vext(); val out = output("$stem $suffix", e); val a = if (af != null && p.audio.isNotEmpty()) listOf("-af", af) else emptyList()
    ff("-i", input, "-map", "0:v:0", "-map", "0:a?", "-vf", "$vf,$EVEN", a, video(e, 21), out, seconds = seconds(p.duration)); expect(out, seconds(p.duration))
}
private fun tempo(x: Double): String { var r = x; val l = mutableListOf<String>(); while (r > 2) { l += "atempo=2"; r /= 2 }; while (r < .5) { l += "atempo=0.5"; r /= .5 }; return (l + "atempo=${r.f()}").joinToString(",") }

object MediaModule {
    fun register() {
        Forge.add(FFmpegEngine)
        (AUDIO + VIDEO).forEach { e -> Forge.validators[e] = { f -> if (FFmpegEngine.probe(f).streams.isEmpty()) fail("The result \"${f.name}\" contains no audio or video.") } }
        audioTools(); videoTools()
    }

    private fun audioTools() {
        val A = Category.AUDIO; val both = AUDIO + VIDEO
        add("audio.trim", "Trim audio", A, "Cut out a section. Choose it on the waveform or type exact times.", AUDIO, listOf(
            RangeP("range", "Section", required = true), ChoiceP("mode", "Do this", listOf("keep" to "Keep the section", "cut" to "Remove the section")),
            NumP("fadein", "Fade in (seconds)", "0", 0.0, 60.0), NumP("fadeout", "Fade out (seconds)", "0", 0.0, 60.0), AFMT_SAME, KBPS,
            BoolP("copy", "Copy without re-encoding", help = "No quality loss, but cuts land on the nearest audio frame and fades are off", advanced = true))) {
            val p = needAudio(); val r = TimeRange.parse(args.str("range")); val end = minOf(r.end ?: p.duration, p.duration)
            if (r.start >= end) fail("The section starts after the end of the file (${p.duration.f()} s).")
            val len = end - r.start
            if (args.str("mode") == "cut") { if (p.duration - len < .05) fail("That would remove the whole file.")
                filter("aselect='not(between(t,${r.start.f()},${end.f()}))',asetpts=N/SR/TB", "cut") { it - len }
            } else if (args.bool("copy")) { val out = output("$stem trimmed", Names.ext(input.name))
                ff("-ss", r.start.f(), "-i", input, "-t", len.f(), "-map", "0:a:0", "-c", "copy", out, seconds = len); expect(out, len)
            } else { val (enc, ext) = audio(fmt()); val out = output("$stem trimmed", ext)
                val fades = listOfNotNull(args.num("fadein").takeIf { it > 0 }?.let { "afade=t=in:d=${minOf(it, len).f()}" }, args.num("fadeout").takeIf { it > 0 }?.let { "afade=t=out:st=${(len - it).coerceAtLeast(0.0).f()}:d=${minOf(it, len).f()}" })
                ff("-ss", r.start.f(), "-i", input, "-t", len.f(), "-map", "0:a:0", if (fades.isEmpty()) emptyList<String>() else listOf("-af", fades.joinToString(",")), art(ext), enc, out, seconds = len); expect(out, len) }
        }
        add("audio.convert", "Convert audio", A, "Change format, bitrate, sample rate or channels.", AUDIO, listOf(AFMT, KBPS, RATE, CH, BITS, BoolP("tags", "Keep tags and artwork", true, advanced = true)), batch = true) {
            val p = needAudio(); val (enc, ext) = audio(args.str("fmt")); val out = output(stem, ext); val t = args.bool("tags")
            ff("-i", input, "-map", "0:a:0", if (t) art(ext) else emptyList<String>(), enc, "-map_metadata", if (t) 0 else -1, out, seconds = p.duration); expect(out, p.duration)
        }
        add("video.toaudio", "Video to audio", Category.VIDEO, "Save the soundtrack of a video as an audio file.", VIDEO, listOf(
            AFMT.copy(options = AFMT.options + ("copy" to "Original audio, untouched")), KBPS, RangeP("range", "Section", "Blank = the whole video"),
            NumP("track", "Audio track", "1", 1.0, 64.0, advanced = true), BoolP("all", "Extract every audio track", advanced = true), RATE, CH, BITS), batch = true) {
            val p = needAudio(); val r = args.str("range").takeIf { it.isNotBlank() }?.let(TimeRange::parse); val end = minOf(r?.end ?: p.duration, p.duration); val st = r?.start ?: 0.0
            if (p.duration > 0 && st >= end) fail("The section starts after the end of the video."); val len = end - st
            val tracks = if (args.bool("all")) p.audio.indices.toList() else listOf(args.int("track") - 1)
            if (tracks.any { it !in p.audio.indices }) fail("This video has ${p.audio.size} audio track(s).")
            tracks.forEachIndexed { k, t ->
                val (enc, ext) = if (args.str("fmt") == "copy") listOf("-c:a", "copy") to when (p.audio[t].optString("codec_name")) { "aac", "alac" -> "m4a"; "mp3" -> "mp3"; "opus" -> "opus"; "vorbis" -> "ogg"; "flac" -> "flac"; "ac3" -> "ac3"; else -> "mka" } else audio(args.str("fmt"))
                val out = output(if (tracks.size > 1) "$stem track ${t + 1}" else stem, ext, tracks.size == 1)
                ff(if (r != null) listOf("-ss", st.f()) else emptyList<String>(), "-i", input, if (r != null) listOf("-t", len.f()) else emptyList<String>(), "-map", "0:a:$t", "-vn", enc, "-map_metadata", 0, out,
                    seconds = len, from = k / tracks.size.toFloat(), to = (k + 1) / tracks.size.toFloat(), label = "Extracting audio")
                if (tracks.size == 1) expect(out, len, 2.0) }
        }
        add("audio.merge", "Join audio", A, "Play files one after another, with an optional crossfade.", both, listOf(NumP("fade", "Crossfade (seconds)", "0", 0.0, 30.0), AFMT, KBPS), min = 2, max = 100) {
            val ps = inputs.map { needAudio(it).duration }; val x = args.num("fade"); if (x > 0 && ps.any { it <= x * 2 }) fail("The crossfade is too long for one of these files.")
            val n = inputs.size; val prep = inputs.indices.joinToString("") { "[$it:a:0]aformat=sample_fmts=fltp:sample_rates=48000:channel_layouts=stereo[s$it];" }
            val g = if (x == 0.0) prep + inputs.indices.joinToString("") { "[s$it]" } + "concat=n=$n:v=0:a=1[o]" else prep + (1 until n).joinToString(";") { "[${if (it == 1) "s0" else "m${it - 1}"}][s$it]acrossfade=d=${x.f()}[${if (it == n - 1) "o" else "m$it"}]" }
            val total = ps.sum() - x * (n - 1); val (enc, ext) = audio(args.str("fmt")); val out = output("Joined", ext)
            ff(inputs.flatMap { listOf("-i", it.path) }, "-filter_complex", g, "-map", "[o]", enc, out, seconds = total); expect(out, total)
        }
        add("audio.mix", "Mix audio together", A, "Layer files so they play at the same time.", AUDIO, listOf(AFMT, KBPS, ChoiceP("len", "Length", listOf("longest" to "Longest file", "shortest" to "Shortest file", "first" to "First file"))), min = 2, max = 16) {
            val ps = inputs.map { needAudio(it).duration }; val t = when (args.str("len")) { "shortest" -> ps.min(); "first" -> ps[0]; else -> ps.max() }; val (enc, ext) = audio(args.str("fmt")); val out = output("Mix", ext)
            ff(inputs.flatMap { listOf("-i", it.path) }, "-filter_complex", inputs.indices.joinToString("") { "[$it:a:0]" } + "amix=inputs=${inputs.size}:duration=${args.str("len")}[o]", "-map", "[o]", enc, out, seconds = t); expect(out, t)
        }
        add("audio.split", "Split audio", A, "Cut a long recording into equal parts, or wherever it goes quiet.", AUDIO, listOf(ChoiceP("mode", "Split", listOf("time" to "Every N seconds", "silence" to "At silences")),
            NumP("n", "Seconds per part", "600", 1.0, 86400.0), NumP("db", "Silence is below (dB)", "-35", -90.0, -5.0, advanced = true), NumP("gap", "Shortest silence (seconds)", "0.7", .1, 30.0, advanced = true), AFMT_SAME, KBPS)) {
            val p = needAudio(); val cuts = if (args.str("mode") == "time") generateSequence(args.num("n")) { it + args.num("n") }.takeWhile { it < p.duration - .05 }.toList() else {
                progress(0f, "Listening for silences"); val (c, log) = 0 to File(work, "s.txt")
                ff("-i", input, "-map", "0:a:0", "-af", "silencedetect=n=${args.num("db").f()}dB:d=${args.num("gap").f()},ametadata=print:file=${log.name}", "-f", "null", "-", seconds = p.duration, to = .4f, label = "Listening for silences")
                val s = Regex("silence_start=([\\d.]+)").findAll(log.readText()).map { it.groupValues[1].toDouble() }.toList(); val e = Regex("silence_end=([\\d.]+)").findAll(log.readText()).map { it.groupValues[1].toDouble() }.toList()
                s.zip(e).map { (a, b) -> (a + b) / 2 }.filter { it > .3 && it < p.duration - .3 }.also { if (it.isEmpty()) fail("No silences matched. Try a higher level, such as -30 dB, or a shorter gap.") } }
            if (cuts.isEmpty()) fail("The file is shorter than one part."); if (cuts.size > 998) fail("That would make ${cuts.size + 1} files. Choose longer parts.")
            val edges = listOf(0.0) + cuts + p.duration; val (enc, ext) = audio(fmt())
            edges.zipWithNext().forEachIndexed { i, (a, b) -> ff("-ss", a.f(), "-i", input, "-t", (b - a).f(), "-map", "0:a:0", enc, output("$stem ${"%03d".format(i + 1)}", ext, false), seconds = b - a, from = .4f + .6f * i / cuts.size.inc(), to = .4f + .6f * (i + 1) / cuts.size.inc(), label = "Part ${i + 1} of ${cuts.size + 1}") }
        }
        add("audio.volume", "Volume and loudness", A, "Make a file louder, quieter, or match a standard level.", AUDIO, listOf(ChoiceP("mode", "Method", listOf("loud" to "Even out loudness", "peak" to "Raise to maximum without clipping", "gain" to "Fixed change")),
            ChoiceP("lufs", "Loudness target", listOf("-16" to "Podcast (-16 LUFS)", "-14" to "Streaming (-14 LUFS)", "-23" to "Broadcast (-23 LUFS)")), NumP("db", "Fixed change (dB)", "3", -60.0, 40.0), AFMT_SAME, KBPS), batch = true) {
            when (args.str("mode")) { "loud" -> filter("loudnorm=I=${args.int("lufs")}:TP=-1.5:LRA=11,aresample=48000", "levelled"); "gain" -> filter("volume=${args.num("db").f()}dB", "volume")
                else -> { needAudio(); val log = File(work, "v.txt"); ff("-i", input, "-map", "0:a:0", "-af", "astats=metadata=1:measure_perchannel=none,ametadata=print:key=lavfi.astats.Overall.Peak_level:file=${log.name}", "-f", "null", "-", seconds = 0.0, label = "Measuring peak")
                    val peak = Regex("Peak_level=(-?[\\d.]+)").findAll(log.readText()).lastOrNull()?.groupValues?.get(1)?.toDouble() ?: fail("This file is silent."); filter("volume=${(-1.0 - peak).f()}dB", "normalised") } }
        }
        add("audio.speed", "Speed and pitch", A, "Change tempo and pitch independently.", AUDIO, listOf(NumP("speed", "Speed (1 = normal)", "1.25", .25, 4.0), NumP("semi", "Pitch (semitones)", "0", -24.0, 24.0), AFMT_SAME, KBPS), batch = true) {
            val s = args.num("speed"); filter("rubberband=tempo=${s.f()}:pitch=${String.format(Locale.ROOT, "%.6f", Math.pow(2.0, args.num("semi") / 12))}", "retimed") { it / s } }
        add("audio.clean", "Clean up and equalise", A, "Reduce hiss and hum, shorten silences, and shape the tone.", AUDIO, listOf(NumP("nr", "Noise reduction (dB, 0 = off)", "12", 0.0, 60.0), ChoiceP("hum", "Mains hum", listOf("0" to "Off", "50" to "Remove 50 Hz", "60" to "Remove 60 Hz")), BoolP("sil", "Shorten long silences"),
            NumP("bass", "Bass (dB)", "0", -20.0, 20.0), NumP("treble", "Treble (dB)", "0", -20.0, 20.0), NumP("hp", "Cut below (Hz, 0 = off)", "0", 0.0, 5000.0, advanced = true), NumP("lp", "Cut above (Hz, 0 = off)", "0", 0.0, 22000.0, advanced = true), BoolP("comp", "Compress dynamic range", advanced = true), AFMT_SAME, KBPS), batch = true) {
            val c = buildList { val hum = args.int("hum"); if (args.num("hp") > 0) add("highpass=f=${args.num("hp").f()}"); if (args.num("lp") > 0) add("lowpass=f=${args.num("lp").f()}"); if (hum > 0) (1..4).forEach { add("bandreject=f=${hum * it}:width_type=q:w=30") }
                if (args.num("nr") > 0) add("afftdn=nr=${args.num("nr").coerceAtLeast(.01).f()}:nf=-40"); if (args.num("bass") != 0.0) add("bass=g=${args.num("bass").f()}"); if (args.num("treble") != 0.0) add("treble=g=${args.num("treble").f()}")
                if (args.bool("comp")) add("acompressor=threshold=-20dB:ratio=3:attack=10:release=200:makeup=2"); if (args.bool("sil")) add("silenceremove=start_periods=1:start_threshold=-45dB:stop_periods=-1:stop_duration=0.6:stop_threshold=-45dB"); add("alimiter=limit=0.97:level=false") }
            if (args.bool("sil")) { val p = needAudio(); val (enc, ext) = audio(fmt()); ff("-i", input, "-map", "0:a:0", "-af", c.joinToString(","), enc, output("$stem cleaned", ext), seconds = p.duration) } else filter(c.joinToString(","), "cleaned") }
        add("audio.effects", "Reverse, loop and channels", A, "Simple transformations.", AUDIO, listOf(ChoiceP("mode", "Effect", listOf("reverse" to "Reverse", "loop" to "Repeat", "left" to "Left channel only", "right" to "Right channel only", "swap" to "Swap left and right", "mono" to "Mix to mono")), NumP("n", "Times to play (Repeat)", "2", 2.0, 100.0), AFMT_SAME, KBPS)) {
            when (args.str("mode")) { "reverse" -> { if (needAudio().duration > 1200) fail("Reversing is limited to 20 minutes because the whole file has to fit in memory."); filter("areverse", "reversed") }
                "loop" -> { val p = needAudio(); val n = args.int("n"); val (enc, ext) = audio(fmt()); val o = output("$stem x$n", ext); ff("-stream_loop", n - 1, "-i", input, "-map", "0:a:0", enc, o, seconds = p.duration * n); expect(o, p.duration * n, 2.0) }
                "left" -> filter("pan=mono|c0=c0", "left"); "right" -> { if (needAudio().audio[0].optInt("channels") < 2) fail("This file is already mono."); filter("pan=mono|c0=c1", "right") }
                "swap" -> { if (needAudio().audio[0].optInt("channels") != 2) fail("This needs a stereo file."); filter("pan=stereo|c0=c1|c1=c0", "swapped") }; else -> filter("aformat=channel_layouts=mono", "mono") } }
        add("audio.tags", "Edit audio tags", A, "Title, artist, album and artwork. The sound is not re-encoded. Pick a picture as well to set the cover.", setOf("mp3", "m4a", "flac", "ogg", "opus") + PIC, listOf(TextP("title", "Title"), TextP("artist", "Artist"), TextP("album", "Album"), TextP("album_artist", "Album artist", advanced = true), TextP("genre", "Genre"), TextP("date", "Year"), TextP("track", "Track number", advanced = true), TextP("composer", "Composer", advanced = true), TextP("comment", "Comment", advanced = true),
            BoolP("clear", "Remove all existing tags first", help = "Otherwise blank fields keep their current value")), max = 2) {
            val a = inputs.firstOrNull { Names.ext(it.name) !in PIC } ?: fail("Include an audio file."); val pic = inputs.firstOrNull { it !== a }; val p = needAudio(a); val e = Names.ext(a.name)
            if (pic != null && (Names.ext(a.name) in setOf("mp3", "m4a", "flac")).not()) fail("Artwork can be added to MP3, M4A and FLAC files.")
            val tags = listOf("title", "artist", "album", "album_artist", "genre", "date", "track", "composer", "comment").filter { args.str(it).isNotBlank() }.flatMap { listOf(if (e in setOf("ogg", "opus")) "-metadata:s:a:0" else "-metadata", "$it=${args.str(it).replace("\n", " ")}") }
            if (tags.isEmpty() && pic == null && !args.bool("clear")) fail("Nothing to change.")
            val out = output("${Names.stem(a.name)} tagged", e); val clear = if (args.bool("clear")) listOf("-map_metadata", "-1", "-map_metadata:s:a", "-1") else emptyList()
            if (pic != null) ff("-i", a, "-i", pic, "-map", "0:a:0", "-map", "1:v:0", "-c:a", "copy", "-c:v", "mjpeg", "-pix_fmt", "yuvj420p", "-disposition:v:0", "attached_pic", clear, tags, if (e == "mp3") listOf("-id3v2_version", 3) else emptyList<String>(), out, seconds = p.duration)
            else ff("-i", a, "-map", "0:a:0", if (args.bool("clear")) emptyList() else art(e), "-c", "copy", clear, tags, if (e == "mp3") listOf("-id3v2_version", 3) else emptyList<String>(), out, seconds = p.duration); expect(out, p.duration) }
        add("audio.tone", "Tone and noise generator", A, "Create test tones, sweeps and noise. Start with your volume low: steady tones can harm hearing.", emptySet(), listOf(ChoiceP("kind", "Sound", listOf("sine" to "Sine", "square" to "Square", "triangle" to "Triangle", "saw" to "Sawtooth", "sweep" to "Frequency sweep", "binaural" to "Different tone in each ear", "white" to "White noise", "pink" to "Pink noise", "brown" to "Brown noise")),
            NumP("hz", "Frequency (Hz)", "440", 1.0, 20000.0), NumP("hz2", "Second frequency (Hz)", "880", 1.0, 20000.0, "Sweep end, or right ear"), NumP("sec", "Duration (seconds)", "10", .1, 7200.0), NumP("vol", "Volume (%)", "20", 1.0, 100.0), AFMT, KBPS), min = 0, max = 0) {
            val a = args.num("hz").f(); val b = args.num("hz2").f(); val t = args.num("sec"); val v = (args.num("vol") / 100).f(); val ph = "mod($a*t\\,1)"
            fun expr(e: String) = "aevalsrc=exprs='$e':s=48000:d=${t.f()}"
            val src = when (args.str("kind")) { "square" -> expr("$v*(2*lt($ph\\,0.5)-1)"); "triangle" -> expr("$v*(4*abs($ph-0.5)-1)"); "saw" -> expr("$v*(2*$ph-1)"); "sweep" -> expr("$v*sin(2*PI*($a*t+($b-$a)*t*t/(2*${t.f()})))"); "binaural" -> expr("$v*sin(2*PI*$a*t)|$v*sin(2*PI*$b*t)")
                "white", "pink", "brown" -> "anoisesrc=color=${args.str("kind")}:a=$v:r=48000:d=${t.f()}"; else -> expr("$v*sin(2*PI*$a*t)") }
            val (enc, ext) = audio(args.str("fmt")); val out = output("Tone ${args.str("kind")}", ext); ff("-f", "lavfi", "-i", src, enc, out, seconds = t); expect(out, t) }
        add("media.inspect", "Inspect audio or video", A, "Codecs, resolution, bitrate, tracks, chapters and tags as a JSON report.", both, batch = true) { output("$stem report", "json").writeText(FFmpegEngine.probe(input).json.toString(2)) }
    }

    private fun videoTools() {
        val V = Category.VIDEO
        add("video.convert", "Convert video", V, "Change container or codec. Copying is instant and lossless when the new format allows it.", VIDEO + "gif", listOf(VF, ChoiceP("codec", "Video", listOf("copy" to "Copy without re-encoding if possible", "h264" to "H.264 (plays everywhere)", "h265" to "H.265 (smaller, slower)"), "h264", "WebM always uses VP9"),
            ChoiceP("res", "Resolution", listOf("0" to "Keep", "2160" to "4K", "1440" to "1440p", "1080" to "1080p", "720" to "720p", "480" to "480p", "360" to "360p")), NumP("fps", "Frame rate (0 = keep)", "0", 0.0, 120.0, advanced = true), NumP("crf", "Quality (lower is better)", "21", 0.0, 51.0, advanced = true), SPEED), batch = true) {
            val p = needVideo(); val e = args.str("vfmt"); val out = output(stem, e); val res = args.int("res")
            if (args.str("codec") == "copy") { if (res > 0 || args.num("fps") > 0) fail("Changing resolution or frame rate needs re-encoding. Choose H.264 or H.265.")
                ff("-i", input, "-map", "0:v:0", "-map", "0:a?", "-c", "copy", if (e != "mkv" && e != "webm") listOf("-movflags", "+faststart") else emptyList<String>(), out, seconds = p.duration) }
            else { val vf = listOfNotNull(if (res > 0) "scale=-2:'min($res,ih)'" else null, args.num("fps").takeIf { it > 0 }?.let { "fps=${it.f()}" }, EVEN).joinToString(","); ff("-i", input, "-map", "0:v:0", "-map", "0:a?", "-vf", vf, video(e, args.int("crf"), args.str("codec") == "h265"), out, seconds = p.duration) }
            expect(out, p.duration) }
        add("video.compress", "Compress video", V, "Make a video smaller by quality, or aim for a file size.", VIDEO, listOf(ChoiceP("preset", "Preset", listOf("balanced" to "Balanced", "high" to "High quality", "small" to "Messaging (720p)", "max" to "Smallest (480p)", "size" to "Target file size")), NumP("mb", "Target size (MB)", "25", .5, 100000.0, "Used by \"Target file size\"; best effort"), BoolP("h265", "Use H.265", help = "About a third smaller, but slower and not playable everywhere"), SPEED), batch = true) {
            val p = needVideo(); val out = output("$stem compressed", "mp4"); val pre = args.str("preset")
            if (pre == "size") { if (p.duration <= 0) fail("The length of this video is unknown, so a target size cannot be used."); val total = args.num("mb") * 8 * 1024 * .97 / p.duration * 1.024; val ab = if (p.audio.isEmpty()) 0.0 else (total * .15).coerceIn(32.0, 128.0); val vb = total - ab
                if (vb < 40) fail("That is too small for a video of this length. Try at least ${Math.ceil((40 + ab) * p.duration / 8000).toInt()} MB.")
                val h = when { vb < 350 -> 360; vb < 900 -> 480; vb < 2500 -> 720; else -> 1080 }; val c = if (args.bool("h265")) "libx265" else "libx264"
                ff("-i", input, "-map", "0:v:0", "-map", "0:a:0?", "-vf", "scale=-2:'min($h,ih)',$EVEN", "-c:v", c, "-b:v", "${vb.toInt()}k", "-maxrate", "${(vb * 1.3).toInt()}k", "-bufsize", "${(vb * 2).toInt()}k", "-preset", args.str("speed"), "-pix_fmt", "yuv420p", if (c == "libx265") listOf("-tag:v", "hvc1") else emptyList<String>(), "-c:a", "aac", "-b:a", "${ab.toInt()}k", "-movflags", "+faststart", out, seconds = p.duration)
                if (out.length() > args.num("mb") * 1048576) warn("The result is ${bytes(out.length())}, slightly over the target.")
            } else { val (crf, h) = when (pre) { "high" -> 22 to 0; "small" -> 28 to 720; "max" -> 32 to 480; else -> 26 to 1080 }; ff("-i", input, "-map", "0:v:0", "-map", "0:a:0?", "-vf", if (h > 0) "scale=-2:'min($h,ih)',$EVEN" else EVEN, video("mp4", crf, args.bool("h265")), "-b:a", if (pre == "max") "64k" else "128k", out, seconds = p.duration) }
            expect(out, p.duration); if (out.length() >= input.length()) warn("The result is not smaller; this video was already well compressed.") }
        add("video.trim", "Trim video", V, "Keep one section of a video.", VIDEO, listOf(RangeP("range", "Section", required = true), ChoiceP("mode", "Method", listOf("exact" to "Exact (re-encodes)", "fast" to "Instant (starts at the nearest keyframe)")))) {
            val p = needVideo(); val r = TimeRange.parse(args.str("range")); val end = minOf(r.end ?: p.duration, p.duration); if (r.start >= end) fail("The section starts after the end of the video (${p.duration.f()} s)."); val len = end - r.start
            if (args.str("mode") == "fast") { ff("-ss", r.start.f(), "-i", input, "-t", len.f(), "-map", "0:v:0", "-map", "0:a?", "-c", "copy", "-avoid_negative_ts", "make_zero", output("$stem trimmed", Names.ext(input.name)), seconds = len); warn("The start may be a few seconds early because the video was not re-encoded.") }
            else { val e = vext(); val out = output("$stem trimmed", e); ff("-ss", r.start.f(), "-i", input, "-t", len.f(), "-map", "0:v:0", "-map", "0:a?", "-vf", EVEN, video(e, 19), out, seconds = len); expect(out, len) } }
        add("video.merge", "Join videos", V, "Play videos one after another. Sizes are matched to the first video with black bars where needed.", VIDEO, listOf(SPEED), min = 2, max = 50) {
            val ps = inputs.map { needVideo(it) }; val s = ps[0].video[0]; val turned = Math.abs(s.optJSONArray("side_data_list")?.optJSONObject(0)?.optInt("rotation") ?: 0) % 180 == 90
            val w = (if (turned) s.getInt("height") else s.getInt("width")) / 2 * 2; val h = (if (turned) s.getInt("width") else s.getInt("height")) / 2 * 2
            val g = inputs.indices.joinToString("") { i -> "[$i:v:0]scale=$w:$h:force_original_aspect_ratio=decrease,pad=$w:$h:(ow-iw)/2:(oh-ih)/2,setsar=1,fps=30,format=yuv420p[v$i];" + (if (ps[i].audio.isEmpty()) "anullsrc=r=48000:cl=stereo,atrim=duration=${ps[i].duration.f()}" else "[$i:a:0]aformat=sample_fmts=fltp:sample_rates=48000:channel_layouts=stereo,apad,atrim=duration=${ps[i].duration.f()}") + "[a$i];" } + inputs.indices.joinToString("") { "[v$it][a$it]" } + "concat=n=${inputs.size}:v=1:a=1[v][a]"
            val t = ps.sumOf { it.duration }; val out = output("Joined", "mp4"); ff(inputs.flatMap { listOf("-i", it.path) }, "-filter_complex", g, "-map", "[v]", "-map", "[a]", video("mp4", 21), out, seconds = t); expect(out, t, 2.0) }
        add("video.transform", "Rotate, flip, crop and resize", V, "Change the frame of a video.", VIDEO, listOf(ChoiceP("turn", "Rotate or flip", listOf("none" to "None", "transpose=1" to "90° right", "transpose=2" to "90° left", "hflip,vflip" to "180°", "hflip" to "Mirror", "vflip" to "Upside down")), TextP("crop", "Crop to width:height:x:y", help = "Pixels, e.g. 720:720:0:280", advanced = true, rule = { if (Regex("\\d+:\\d+:\\d+:\\d+").matches(it)) null else "Use width:height:x:y" }),
            NumP("w", "New width (0 = automatic)", "0", 0.0, 7680.0), NumP("h", "New height (0 = automatic)", "0", 0.0, 4320.0), SPEED), batch = true) {
            val w = args.int("w"); val h = args.int("h"); val f = listOfNotNull(args.str("crop").ifBlank { null }?.let { "crop=$it" }, args.str("turn").takeIf { it != "none" }, if (w > 0 || h > 0) "scale=${if (w > 0) w else -2}:${if (h > 0) h else -2}" else null)
            if (f.isEmpty()) fail("Choose at least one change."); vfilter(f.joinToString(","), "transformed") }
        add("video.look", "Colour, blur, text and speed", V, "Adjust the picture, burn in a caption, or change speed.", VIDEO, listOf(NumP("pace", "Speed (1 = normal)", "1", .1, 10.0), NumP("bright", "Brightness", "0", -1.0, 1.0), NumP("contrast", "Contrast", "1", 0.0, 3.0), NumP("sat", "Saturation (0 = grayscale)", "1", 0.0, 3.0), TextP("text", "Caption"), ChoiceP("pos", "Caption position", listOf("b" to "Bottom", "t" to "Top", "c" to "Centre")), BoolP("stab", "Reduce camera shake", advanced = true), BoolP("rev", "Reverse (up to 30 s)", advanced = true), SPEED)) {
            val s = args.num("pace"); val p = needVideo(); if (args.bool("rev") && p.duration > 30) fail("Reversing is limited to 30 seconds because every frame has to fit in memory.")
            val f = buildList { if (args.bool("stab")) add("deshake"); if (args.num("bright") != 0.0 || args.num("contrast") != 1.0 || args.num("sat") != 1.0) add("eq=brightness=${args.num("bright").f()}:contrast=${args.num("contrast").f()}:saturation=${args.num("sat").f()}")
                if (args.str("text").isNotBlank()) { File(work, "cap.txt").writeText(args.str("text")); add("drawtext=fontfile=/system/fonts/Roboto-Regular.ttf:textfile=cap.txt:expansion=none:fontcolor=white:fontsize=h/18:box=1:boxcolor=black@0.5:boxborderw=12:x=(w-text_w)/2:y=${when (args.str("pos")) { "t" -> "h/20"; "c" -> "(h-text_h)/2"; else -> "h-text_h-h/20" }}") }
                if (args.bool("rev")) add("reverse"); if (s != 1.0) add("setpts=PTS/${s.f()}") }
            if (f.isEmpty()) fail("Choose at least one change."); vfilter(f.joinToString(","), "edited", listOfNotNull(if (args.bool("rev")) "areverse" else null, if (s != 1.0) tempo(s) else null).joinToString(",").ifEmpty { null }) { it / s } }
        add("video.sound", "Replace, add or remove sound", V, "Mute a video, or pick an audio file too and use it as the soundtrack.", VIDEO + AUDIO, listOf(ChoiceP("mode", "Do this", listOf("mute" to "Remove sound", "replace" to "Replace with the audio file", "mix" to "Mix the audio file in")), NumP("vol", "Audio file volume (%)", "100", 0.0, 400.0), NumP("delay", "Start the audio after (seconds)", "0", 0.0, 36000.0, advanced = true)), max = 2) {
            val v = inputs.firstOrNull { Names.ext(it.name) in VIDEO } ?: fail("Include a video."); val p = needVideo(v); val a = inputs.firstOrNull { it !== v }; val e = Names.ext(v.name).let { if (it in setOf("mp4", "mov", "m4v", "mkv", "webm")) it else "mkv" }; val out = output("${Names.stem(v.name)} ${if (args.str("mode") == "mute") "silent" else "new sound"}", e)
            if (args.str("mode") == "mute") ff("-i", v, "-map", "0:v:0", "-c", "copy", "-an", out, seconds = p.duration) else { if (a == null) fail("Pick an audio file as well as the video."); needAudio(a)
                val g = "[1:a:0]volume=${(args.num("vol") / 100).f()},adelay=${(args.num("delay") * 1000).toInt()}:all=1[n]" + if (args.str("mode") == "mix" && p.audio.isNotEmpty()) ";[0:a:0][n]amix=inputs=2:duration=longest:normalize=0,alimiter=limit=0.97:level=false,apad[o]" else ";[n]apad[o]"
                ff("-i", v, "-i", a, "-filter_complex", g, "-map", "0:v:0", "-map", "[o]", "-c:v", "copy", "-c:a", if (e == "webm") "libopus" else "aac", "-b:a", "192k", "-t", p.duration.f(), out, seconds = p.duration) }
            if ((FFmpegEngine.probe(out).audio.isEmpty()) != (args.str("mode") == "mute")) fail("The soundtrack was not changed as expected, so nothing was saved."); expect(out, p.duration) }
        add("video.gif", "Video to GIF", V, "Make an animated GIF from part of a video.", VIDEO, listOf(RangeP("range", "Section", "Blank = the first 10 seconds"), NumP("w", "Width (pixels)", "480", 64.0, 1920.0), NumP("fps", "Frames per second", "12", 1.0, 50.0), ChoiceP("loop", "Loop", listOf("0" to "Forever", "-1" to "Play once")))) {
            val p = needVideo(); val r = args.str("range").ifBlank { "0-10" }.let(TimeRange::parse); val len = minOf(r.end ?: p.duration, p.duration) - r.start; if (len <= 0) fail("The section starts after the end of the video."); if (len > 60) warn("Long GIFs become very large files.")
            ff("-ss", r.start.f(), "-t", len.f(), "-i", input, "-filter_complex", "[0:v:0]fps=${args.num("fps").f()},scale=${args.int("w")}:-1:flags=lanczos,split[a][b];[a]palettegen[p];[b][p]paletteuse", "-loop", args.str("loop"), output(stem, "gif"), seconds = len) }
        add("video.frames", "Extract frames", V, "Save stills or a contact sheet.", VIDEO + "gif", listOf(ChoiceP("mode", "Save", listOf("every" to "One frame every N seconds", "one" to "One frame at a time", "sheet" to "Contact sheet (4 x 4)", "all" to "Every frame")), NumP("n", "Seconds", "5", 0.0, 86400.0, "Interval, or the time of the single frame"), ChoiceP("ifmt", "Format", listOf("jpg" to "JPG", "png" to "PNG", "webp" to "WebP")))) {
            val p = needVideo(); val e = args.str("ifmt"); val n = args.num("n"); val q = if (e == "jpg") listOf("-q:v", "2") else emptyList(); val pattern = File(adoptDir, "${Names.safe(stem).replace("%", "_")} %05d.$e")
            when (args.str("mode")) { "one" -> { if (n >= p.duration && p.duration > 0) fail("The video is only ${p.duration.f()} seconds long."); ff("-ss", n.f(), "-i", input, "-frames:v", 1, q, output("$stem frame", e), seconds = 0.0) }
                "sheet" -> ff("-i", input, "-vf", "fps=${String.format(Locale.ROOT, "%.6f", 16 / p.duration.coerceAtLeast(.5))},scale=480:-2,tile=4x4:padding=8:margin=8", "-frames:v", 1, q, output("$stem sheet", e), seconds = p.duration)
                "all" -> { if (p.duration > 120) fail("Saving every frame is limited to videos up to two minutes. Trim the video first."); ff("-i", input, "-fps_mode", "passthrough", q, pattern, seconds = p.duration); adopt(adoptDir) }
                else -> { if (n < .02) fail("Choose a longer interval."); if (p.duration / n > 5000) fail("That would save more than 5,000 pictures. Choose a longer interval."); ff("-i", input, "-vf", "fps=1/${n.f()}", q, pattern, seconds = p.duration); adopt(adoptDir) } } }
        add("video.subs", "Subtitles", V, "Extract, add or burn in subtitles. Pick the video and a subtitle file together to add one.", VIDEO + setOf("srt", "vtt", "ass", "ssa"), listOf(ChoiceP("mode", "Do this", listOf("extract" to "Extract all as SRT", "embed" to "Add as a selectable track", "burn" to "Burn into the picture", "remove" to "Remove all subtitles")), NumP("delay", "Shift subtitles (seconds)", "0", -3600.0, 3600.0, "Used when adding a track", true), SPEED), max = 2) {
            val v = inputs.firstOrNull { Names.ext(it.name) in VIDEO } ?: fail("Include a video."); val s = inputs.firstOrNull { it !== v }; val p = needVideo(v); val st = Names.stem(v.name); val e = Names.ext(v.name).let { if (it in setOf("mp4", "mov", "m4v", "mkv")) it else "mkv" }; val m = args.str("mode"); if (m in setOf("embed", "burn") && s == null) fail("Pick a subtitle file as well as the video.")
            when (m) { "extract" -> { if (p.subs.isEmpty()) fail("This video has no subtitle tracks."); p.subs.forEachIndexed { i, x -> if (x.optString("codec_name") in setOf("hdmv_pgs_subtitle", "dvd_subtitle", "dvb_subtitle")) warn("Track ${i + 1} is made of pictures and cannot be saved as text.") else ff("-i", v, "-map", "0:s:$i", output("$st ${x.optJSONObject("tags")?.optString("language").orEmpty().ifEmpty { "subtitles" }} ${i + 1}", "srt", p.subs.size == 1), seconds = 0.0) } }
                "remove" -> ff("-i", v, "-map", "0", "-map", "-0:s", "-c", "copy", output("$st no subtitles", Names.ext(v.name)), seconds = p.duration)
                "embed" -> { val o = output("$st subtitled", e); ff("-i", v, "-itsoffset", args.num("delay").f(), "-i", s!!, "-map", "0:v:0", "-map", "0:a?", "-map", "1:0", "-c:v", "copy", "-c:a", "copy", "-c:s", if (e == "mkv") "srt" else "mov_text", o, seconds = p.duration); if (FFmpegEngine.probe(o).subs.isEmpty()) fail("The subtitles could not be added.") }
                else -> { val f = File(work, "subs.${Names.ext(s!!.name)}"); s.copyTo(f, true); val o = output("$st subtitled", "mp4"); ff("-i", v, "-map", "0:v:0", "-map", "0:a?", "-vf", "subtitles=${f.name}:fontsdir=/system/fonts,$EVEN", video("mp4", 21), o, seconds = p.duration); expect(o, p.duration) } } }
    }
}
