package com.nicholaskmitchell.smylte

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/// The launcher icon is brand/app-icon.svg's frame and tick, written into two
/// vector drawables and the icon's colours by backend/dev/build_app_icon.py.
/// backend/tests/test_app_icon.py checks every generated file is current; this
/// is the same guard from the phone's side, so a new drawing cannot ship to the
/// desktop and the web and quietly not to the phone. The foreground draws the
/// source's launcher frame (data-launcher-d, opened where the tick passes) in
/// @color resources; the monochrome layer draws the closed frame in one ink.
/// Each tag is found first and its attributes read from inside it, so attribute
/// order cannot decide the answer.
class IconDriftTest {
    private val source = File("../brand/app-icon.svg").readText()

    /// The attributes of one tag, by name.
    private fun attributes(tag: String): Map<String, String> =
        Regex("([\\w:-]+)=\"([^\"]*)\"").findAll(tag).associate { it.groupValues[1] to it.groupValues[2] }

    private fun shape(cls: String): Map<String, String> {
        val tags = Regex("<(?:rect|path)\\b[^>]*>").findAll(source).map { attributes(it.value) }
            .filter { it["class"] == cls }.toList()
        assertEquals("brand/app-icon.svg: one $cls", 1, tags.size)
        return tags[0]
    }

    private val frame = shape("frame")
    private val tick = shape("tick")

    private fun paths(drawable: String): List<Map<String, String>> =
        Regex("<path\\b[^>]*>").findAll(File("src/main/res/drawable/$drawable.xml").readText())
            .map { attributes(it.value) }.toList()

    /// `frameData` names the source attribute the layer's frame is drawn from.
    private fun check(drawable: String, frameData: String, frameColour: String, tickColour: String) {
        val paths = paths(drawable)
        assertEquals("$drawable: the frame and the tick", 2, paths.size)
        val expected = listOf(Triple(frame, frame.getValue(frameData), frameColour),
            Triple(tick, tick.getValue("d"), tickColour))
        for ((path, want) in paths.zip(expected)) {
            val (stroke, d, colour) = want
            val what = "$drawable ${stroke["class"]}"
            assertEquals("$what: path", d, path["android:pathData"])
            assertEquals("$what: pen", stroke.getValue("stroke-width").toDouble(),
                path.getValue("android:strokeWidth").toDouble(), 1e-9)
            assertEquals("$what: colour", colour, path["android:strokeColor"])
            assertEquals("$what: cap", "round", path["android:strokeLineCap"])
            assertEquals("$what: join", "round", path["android:strokeLineJoin"])
            assertEquals("$what: a stroke, not a fill", null, path["android:fillColor"])
        }
    }

    @Test
    fun the_foreground_is_the_launcher_frame_and_the_tick_in_the_icon_colours() =
        check("ic_launcher_foreground", "data-launcher-d", "@color/icon_ink", "@color/icon_coral")

    @Test
    fun the_monochrome_layer_is_the_source_in_one_ink() =
        check("ic_launcher_monochrome", "d", "#FF000000", "#FF000000")

    /// The icon_* colours of one values directory, by name.
    private fun colours(dir: String): Map<String, String> =
        Regex("<color name=\"(icon_\\w+)\">(#[0-9A-Fa-f]{6})</color>")
            .findAll(File("src/main/res/$dir/colors.xml").readText())
            .associate { it.groupValues[1] to it.groupValues[2].uppercase() }

    /// The Ornery Labs icon spec's colours, which test_app_icon.py pins on the
    /// generator's side. In light mode the ink and the coral are the source's own.
    @Test
    fun the_icon_colours_are_the_specs_in_light_and_dark() {
        assertEquals("values/colors.xml", mapOf("icon_plate" to "#FBF8F1",
            "icon_ink" to frame.getValue("stroke").uppercase(), "icon_coral" to tick.getValue("stroke").uppercase()),
            colours("values"))
        assertEquals("values-night/colors.xml",
            mapOf("icon_plate" to "#514B44", "icon_ink" to "#EFE8DC", "icon_coral" to "#F09C7E"),
            colours("values-night"))
    }
}
