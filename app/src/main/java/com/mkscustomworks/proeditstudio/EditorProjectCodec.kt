package com.mkscustomworks.proeditstudio

import org.json.JSONArray
import org.json.JSONObject

/** Versioned JSON codec for the complete immutable editing model. */
object EditorProjectCodec {
    private const val VERSION = 1

    fun encode(project: EditorProject): String = JSONObject().apply {
        put("version", VERSION); put("id", project.id); put("name", project.name)
        put("created", project.createdAtEpochMs); put("modified", project.modifiedAtEpochMs)
        put("aspect", project.aspectRatio.name); put("playhead", project.playheadMs)
        put("export", JSONObject().apply {
            put("resolution", project.exportSettings.resolution.name)
            put("fps", project.exportSettings.frameRate); put("bitrate", project.exportSettings.bitrateMbps)
            put("codec", project.exportSettings.codec.name); put("audio", project.exportSettings.includeAudio)
        })
        put("videoTracks", JSONArray().apply { project.videoTracks.forEach { track ->
            put(JSONArray().apply { track.forEach { c -> put(JSONObject().apply {
                put("id",c.id); put("uri",c.sourceUri); put("duration",c.sourceDurationMs)
                put("in",c.sourceInMs); put("out",c.sourceOutMs); put("start",c.timelineStartMs)
                put("volume",c.volume); put("muted",c.muted); put("reverse",c.reverse)
                put("transform", transform(c.transform)); put("color", color(c.color))
                put("speed",JSONArray().apply { c.speedPoints.forEach { put(JSONObject().put("time",it.timeMs).put("value",it.multiplier)) } })
                put("opacity", floats(c.opacityKeyframes)); put("positionX", floats(c.positionXKeyframes))
                put("positionY", floats(c.positionYKeyframes)); put("scale", floats(c.scaleKeyframes))
                put("rotation", floats(c.rotationKeyframes)); put("transition",c.transitionOut.name)
                put("transitionMs",c.transitionDurationMs)
            }) } })
        } })
        put("audioTracks", JSONArray().apply { project.audioTracks.forEach { track ->
            put(JSONArray().apply { track.forEach { c -> put(JSONObject().apply {
                put("id",c.id); put("uri",c.sourceUri); put("kind",c.sourceKind.name)
                put("duration",c.sourceDurationMs); put("in",c.sourceInMs); put("out",c.sourceOutMs)
                put("start",c.timelineStartMs); put("volume",c.volume); put("muted",c.muted)
                put("fadeIn",c.fadeInMs); put("fadeOut",c.fadeOutMs)
                put("volumeFrames",floats(c.volumeKeyframes))
            }) } })
        } })
        put("texts", JSONArray().apply { project.textLayers.forEach { t -> put(JSONObject().apply {
            put("id",t.id); put("text",t.text); put("start",t.timelineStartMs); put("duration",t.durationMs)
            put("font",t.fontFamily); put("size",t.fontSizeSp); put("color",t.colorArgb)
            put("background",t.backgroundArgb ?: JSONObject.NULL); put("outline",t.outlineArgb ?: JSONObject.NULL)
            put("outlineWidth",t.outlineWidth); put("shadow",t.shadowEnabled); put("alignment",t.alignment)
            put("transform",transform(t.transform)); put("opacity",floats(t.opacityKeyframes))
        }) } })
        put("overlays", JSONArray().apply { project.overlayLayers.forEach { o -> put(JSONObject().apply {
            put("id",o.id); put("uri",o.sourceUri); put("start",o.timelineStartMs); put("duration",o.durationMs)
            put("transform",transform(o.transform)); put("opacity",floats(o.opacityKeyframes))
        }) } })
        put("markers", JSONArray().apply { project.markers.forEach { m ->
            put(JSONObject().put("id",m.id).put("position",m.positionMs).put("label",m.label).put("color",m.colorArgb))
        } })
    }.toString()

    fun decode(raw: String): EditorProject {
        val root = JSONObject(raw)
        require(root.optInt("version", 0) in 1..VERSION) { "Unsupported project model version" }
        val export = root.optJSONObject("export") ?: JSONObject()
        val video = mutableListOf<List<VideoClip>>()
        val vt = root.optJSONArray("videoTracks") ?: JSONArray()
        for (i in 0 until vt.length()) {
            val clips = vt.optJSONArray(i) ?: JSONArray()
            video += (0 until clips.length()).mapNotNull { j -> clips.optJSONObject(j)?.let { c ->
                VideoClip(id=c.optString("id"), sourceUri=c.optString("uri"), sourceDurationMs=c.optLong("duration"),
                    sourceInMs=c.optLong("in"), sourceOutMs=c.optLong("out"), timelineStartMs=c.optLong("start"),
                    volume=c.optDouble("volume",1.0).toFloat(), muted=c.optBoolean("muted"),
                    transform=readTransform(c.optJSONObject("transform")), color=readColor(c.optJSONObject("color")),
                    speedPoints=readSpeed(c.optJSONArray("speed")), opacityKeyframes=readFloats(c.optJSONArray("opacity")),
                    positionXKeyframes=readFloats(c.optJSONArray("positionX")), positionYKeyframes=readFloats(c.optJSONArray("positionY")),
                    scaleKeyframes=readFloats(c.optJSONArray("scale")), rotationKeyframes=readFloats(c.optJSONArray("rotation")),
                    reverse=c.optBoolean("reverse"), transitionOut=enumValue(c.optString("transition"),TransitionKind.NONE),
                    transitionDurationMs=c.optLong("transitionMs",500L))
            } }
        }
        if (video.isEmpty()) video += emptyList()
        val audio = mutableListOf<List<AudioClip>>()
        val at = root.optJSONArray("audioTracks") ?: JSONArray()
        for (i in 0 until at.length()) {
            val clips = at.optJSONArray(i) ?: JSONArray()
            audio += (0 until clips.length()).mapNotNull { j -> clips.optJSONObject(j)?.let { c ->
                AudioClip(id=c.optString("id"),sourceUri=c.optString("uri"),
                    sourceKind=enumValue(c.optString("kind"),AudioSourceKind.LOCAL_FILE),
                    sourceDurationMs=c.optLong("duration"),sourceInMs=c.optLong("in"),sourceOutMs=c.optLong("out"),
                    timelineStartMs=c.optLong("start"),volume=c.optDouble("volume",1.0).toFloat(),
                    muted=c.optBoolean("muted"),fadeInMs=c.optLong("fadeIn"),fadeOutMs=c.optLong("fadeOut"),
                    volumeKeyframes=readFloats(c.optJSONArray("volumeFrames")))
            } }
        }
        val texts = root.optJSONArray("texts") ?: JSONArray()
        val overlays = root.optJSONArray("overlays") ?: JSONArray()
        val markers = root.optJSONArray("markers") ?: JSONArray()
        return EditorProject(id=root.optString("id"),name=root.optString("name","Untitled project"),
            createdAtEpochMs=root.optLong("created",System.currentTimeMillis()),modifiedAtEpochMs=root.optLong("modified",System.currentTimeMillis()),
            aspectRatio=enumValue(root.optString("aspect"),ProjectAspectRatio.ORIGINAL),videoTracks=video,audioTracks=audio,
            textLayers=(0 until texts.length()).mapNotNull { texts.optJSONObject(it)?.let { t -> TextLayer(
                id=t.optString("id"),text=t.optString("text"),timelineStartMs=t.optLong("start"),durationMs=t.optLong("duration"),
                fontFamily=t.optString("font","sans-serif"),fontSizeSp=t.optDouble("size",36.0).toFloat(),
                colorArgb=t.optInt("color",-1),backgroundArgb=t.opt("background").takeUnless { it == JSONObject.NULL } as? Int,
                outlineArgb=t.opt("outline").takeUnless { it == JSONObject.NULL } as? Int,outlineWidth=t.optDouble("outlineWidth").toFloat(),
                shadowEnabled=t.optBoolean("shadow"),alignment=t.optString("alignment","center"),
                transform=readTransform(t.optJSONObject("transform")),opacityKeyframes=readFloats(t.optJSONArray("opacity"))) } },
            overlayLayers=(0 until overlays.length()).mapNotNull { overlays.optJSONObject(it)?.let { o -> OverlayLayer(
                id=o.optString("id"),sourceUri=o.optString("uri"),timelineStartMs=o.optLong("start"),durationMs=o.optLong("duration"),
                transform=readTransform(o.optJSONObject("transform")),opacityKeyframes=readFloats(o.optJSONArray("opacity"))) } },
            markers=(0 until markers.length()).mapNotNull { markers.optJSONObject(it)?.let { m ->
                TimelineMarker(m.optString("id"),m.optLong("position"),m.optString("label","Marker"),m.optInt("color",-1)) } },
            exportSettings=ExportSettings(enumValue(export.optString("resolution"),ExportResolution.SOURCE),
                export.optInt("fps",30),export.optInt("bitrate",12),enumValue(export.optString("codec"),ExportCodec.H264),
                export.optBoolean("audio",true)),playheadMs=root.optLong("playhead"))
    }

    private fun transform(t: Transform2D) = JSONObject().put("x",t.x).put("y",t.y).put("sx",t.scaleX).put("sy",t.scaleY)
        .put("rotation",t.rotationDegrees).put("opacity",t.opacity).put("fit",t.fitMode.name)
    private fun readTransform(t: JSONObject?) = Transform2D(t?.optDouble("x",0.0)?.toFloat() ?: 0f,
        t?.optDouble("y",0.0)?.toFloat() ?: 0f,t?.optDouble("sx",1.0)?.toFloat() ?: 1f,
        t?.optDouble("sy",1.0)?.toFloat() ?: 1f,t?.optDouble("rotation",0.0)?.toFloat() ?: 0f,
        t?.optDouble("opacity",1.0)?.toFloat() ?: 1f,enumValue(t?.optString("fit"),FitMode.FIT))
    private fun color(c: ColorAdjustments) = JSONObject().put("exposure",c.exposure).put("brightness",c.brightness)
        .put("contrast",c.contrast).put("saturation",c.saturation).put("temperature",c.temperature).put("tint",c.tint)
        .put("highlights",c.highlights).put("shadows",c.shadows).put("fade",c.fade).put("vignette",c.vignette).put("sharpen",c.sharpen)
    private fun readColor(c: JSONObject?) = ColorAdjustments(c?.optDouble("exposure",0.0)?.toFloat() ?: 0f,
        c?.optDouble("brightness",0.0)?.toFloat() ?: 0f,c?.optDouble("contrast",1.0)?.toFloat() ?: 1f,
        c?.optDouble("saturation",1.0)?.toFloat() ?: 1f,c?.optDouble("temperature",0.0)?.toFloat() ?: 0f,
        c?.optDouble("tint",0.0)?.toFloat() ?: 0f,c?.optDouble("highlights",0.0)?.toFloat() ?: 0f,
        c?.optDouble("shadows",0.0)?.toFloat() ?: 0f,c?.optDouble("fade",0.0)?.toFloat() ?: 0f,
        c?.optDouble("vignette",0.0)?.toFloat() ?: 0f,c?.optDouble("sharpen",0.0)?.toFloat() ?: 0f)
    private fun floats(frames: List<Keyframe<Float>>) = JSONArray().apply { frames.forEach {
        put(JSONObject().put("time",it.timeMs).put("value",it.value)) } }
    private fun readFloats(a: JSONArray?) = (0 until (a?.length() ?: 0)).mapNotNull { i ->
        a?.optJSONObject(i)?.let { Keyframe(it.optLong("time"),it.optDouble("value").toFloat()) } }
    private fun readSpeed(a: JSONArray?) = (0 until (a?.length() ?: 0)).mapNotNull { i ->
        a?.optJSONObject(i)?.let { SpeedPoint(it.optLong("time"),it.optDouble("value",1.0).toFloat()) } }
        .ifEmpty { listOf(SpeedPoint(0L,1f)) }
    private inline fun <reified T : Enum<T>> enumValue(raw: String?, fallback: T): T =
        try { enumValueOf<T>(raw ?: "") } catch (_: Exception) { fallback }
}
