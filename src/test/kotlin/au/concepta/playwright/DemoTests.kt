package au.concepta.playwright

import com.microsoft.playwright.Page
import com.microsoft.playwright.options.BoundingBox
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.util.Base64
import kotlin.io.path.deleteIfExists
import kotlin.io.path.exists
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.readBytes
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

class DemoPage(page: Page) : ApplicationPage<DemoPage>(page, page.locator("#name")) {
    fun setName(name: String) = apply { page.locator("#name").enterText(name) }
    fun setDate(date: String) = apply { page.locator("#date").enterText(date) }
    fun setSize(size: String) = apply { page.locator("#size").chooseOption(size) }
    fun save() = apply { page.locator("#save").click() }
    fun value(id: String): String = page.locator("#$id").inputValue()
    fun keysPressed(): Int = page.evaluate("window.keys") as Int
    fun saved(): Boolean = page.evaluate("window.saved === true") as Boolean
}

class DemoApp : Application<DemoPage>() {
    override val defaultBaseUrl = "data:text/html,<html><body style='background:white'>" +
            "<input id='name' value='old' onkeydown='window.keys++'><input id='date' type='date'>" +
            "<select id='size'><option value='s'>Small</option><option value='l'>Large &amp; wide</option></select>" +
            "<button id='save' onclick='window.saved=true'>Save</button>" +
            "<script>window.keys=0</script></body></html>"

    override fun getInitialApplicationPage(page: Page) = DemoPage(page)
}

/** One frame of a recorded video: [corner] is the brightness (0-255) near the bottom right, [probe] the colour asked for. */
private data class Frame(val seconds: Double, val corner: Int, val probe: List<Int>)

/** What a browser makes of a recorded video. */
private data class Playback(val width: Int, val height: Int, val frames: List<Frame>) {
    val first get() = frames.first().corner
    val last get() = frames.last().corner
}

class DemoTests {
    @TempDir
    lateinit var directory: Path

    private val options
        get() = DemoOptions(
            directory = directory,
            version = null,
            width = 1000,
            height = 600,
            actionDuration = 50.milliseconds,
            typingDelay = 5.milliseconds,
            background = "#000000",
            titleDuration = 200.milliseconds,
            captionPause = 50.milliseconds,
        )

    private fun play(video: Path, probeX: Int = 0, probeY: Int = 0): Playback = DemoApp().use { app ->
        val result = app.start().page.evaluate(
            """async ([data, x, y]) => {
                const video = document.createElement('video');
                const canvas = document.createElement('canvas');
                const context = canvas.getContext('2d');
                const seen = [];
                const sample = () => {
                    canvas.width = video.videoWidth;
                    canvas.height = video.videoHeight;
                    context.drawImage(video, 0, 0);
                    const colour = (x, y) => [...context.getImageData(x, y, 1, 1).data].slice(0, 3);
                    const corner = colour(canvas.width - 10, canvas.height - 10);
                    seen.push([video.currentTime, (corner[0] + corner[1] + corner[2]) / 3, ...colour(x, y)]);
                    video.requestVideoFrameCallback(sample);
                };
                video.muted = true;
                video.src = 'data:video/webm;base64,' + data;
                // the opening frame, which doubles as the thumbnail, is easily missed once the video plays
                await new Promise((ok, fail) => { video.onloadeddata = ok; video.onerror = fail; });
                sample();
                await new Promise((ok, fail) => { video.onended = ok; video.onerror = fail; video.play().catch(fail); });
                return [[canvas.width, canvas.height], ...seen];
            }""",
            listOf(Base64.getEncoder().encodeToString(video.readBytes()), probeX, probeY),
        )
        val rows = (result as List<*>).map { row -> (row as List<*>).map { (it as Number).toDouble() } }
        val frames = rows.drop(1).map { Frame(it[0], it[1].toInt(), it.drop(2).map(Double::toInt)) }
        Playback(rows[0][0].toInt(), rows[0][1].toInt(), frames)
    }

    @Test
    fun `records the script at full size although tracing is on`() {
        val video = DemoApp().use { app ->
            val start = app.start()
            app.recordDemo("order", options) {
                slide("Orders & <more>", "Subtitle")
                title("Creating an order")
                caption("Fill in the form") { start.setName("Example").save() }
                pause(300.milliseconds)
            }.also { assertThat(start.saved()).isTrue() }
        }

        assertThat(video).isEqualTo(directory.resolve("order.webm").toAbsolutePath())
        val playback = play(video)
        assertThat(playback.width to playback.height).isEqualTo(1000 to 600)
        // the page is white; a picture scaled down by a competing screencast leaves this corner grey
        assertThat(playback.last).isGreaterThan(240)
    }

    @Test
    fun `opens with the slide and no glimpse of the application`() {
        val video = DemoApp().use { app ->
            app.recordDemo("slide", options) {
                slide("Hello", duration = 1.seconds)
                pause(500.milliseconds)
            }
        }
        val playback = play(video)
        assertThat(playback.first).isLessThan(20)
        assertThat(playback.last).isGreaterThan(240)
    }

    @Test
    fun `reveals the application to a script starting with an interaction`() {
        val video = DemoApp().use { app ->
            val start = app.start()
            app.recordDemo("interaction", options) {
                start.save()
                start.page.waitForTimeout(1_000.0)
            }
        }
        assertThat(play(video).last).isGreaterThan(240)
    }

    @Test
    fun `caption returns the result of its actions`() {
        DemoApp().use { app ->
            app.recordDemo("caption", options) {
                assertThat(caption("Six times seven") { 42 }).isEqualTo(42)
            }
        }
    }

    @Test
    fun `enterText types during a demo and fills otherwise`() {
        DemoApp().use { app ->
            val start = app.start()
            start.setName("filled")
            assertThat(start.value("name")).isEqualTo("filled")
            assertThat(start.keysPressed()).isZero()

            app.recordDemo("typing", options) { start.setName("typed") }
            assertThat(start.value("name")).isEqualTo("typed")
            assertThat(start.keysPressed()).isEqualTo("typed".length)

            start.setName("again")
            assertThat(start.keysPressed()).isEqualTo("typed".length)
        }
    }

    @Test
    fun `enterText clears a field and sets a date during a demo`() {
        DemoApp().use { app ->
            val start = app.start()
            app.recordDemo("inputs", options) { start.setName("").setDate("2026-05-17") }
            assertThat(start.value("name")).isEmpty()
            assertThat(start.value("date")).isEqualTo("2026-05-17")
        }
    }

    @Test
    fun `chooseOption selects by label with and without a demo`() {
        DemoApp().use { app ->
            val start = app.start()
            start.setSize("Large & wide")
            assertThat(start.value("size")).isEqualTo("l")

            app.recordDemo("options", options) { start.setSize("Small") }
            assertThat(start.value("size")).isEqualTo("s")
        }
    }

    @Test
    fun `chooseOption shows the options of a dropdown`() {
        lateinit var box: BoundingBox
        val video = DemoApp().use { app ->
            val start = app.start()
            // at the bottom of the page, so the list has to open upwards
            start.page.evaluate("document.querySelector('#size').style = 'position:fixed;bottom:0;left:300px'")
            app.recordDemo("options", options.copy(highlightColor = "#0000ff", optionsPause = 500.milliseconds)) {
                box = start.page.locator("#size").boundingBox()!!
                start.setSize("Large & wide")
                pause(300.milliseconds)
            }
        }
        // the current option, "Small", is the upper of two and tinted with the highlight colour
        val rowAboveTheLast = play(video, box.x.toInt() + 2, (box.y - box.height * 1.6).toInt())
        assertThat(rowAboveTheLast.frames).anyMatch { it.isBlue() }
        assertThat(rowAboveTheLast.frames.last().isBlue()).isFalse()
    }

    @Test
    fun `highlights the target when the cursor has arrived rather than when it sets off`() {
        lateinit var box: BoundingBox
        val video = DemoApp().use { app ->
            val start = app.start()
            start.page.evaluate("document.querySelector('#save').setAttribute('onclick', 'document.body.style.background = \\'black\\'')")
            app.recordDemo("click", options.copy(highlightColor = "#0000ff", actionDuration = 1.seconds)) {
                box = start.page.locator("#save").boundingBox()!!
                pause(300.milliseconds)
                start.save()
                pause(300.milliseconds)
            }
        }
        val frames = play(video, box.x.toInt() - 2, (box.y + box.height / 2).toInt()).frames
        val highlighted = frames.first { it.isBlue() }.seconds
        val clicked = frames.first { it.seconds > highlighted && it.corner < 50 }.seconds
        // the cursor travels for 0.4 of the 1.0 seconds
        assertThat(clicked - highlighted).isBetween(0.3, 0.8)
    }

    private fun Frame.isBlue() = probe[2] - probe[0] > 30

    @Test
    fun `version selects a subdirectory and is available to the script`() {
        DemoApp().use { app ->
            var seen: String? = null
            val video = app.recordDemo("order", options.copy(version = "2.1")) { seen = version }
            assertThat(video).isEqualTo(directory.resolve("2.1/order.webm").toAbsolutePath()).exists()
            assertThat(seen).isEqualTo("2.1")
        }
    }

    @Test
    fun `a failing script keeps the previous recording`() {
        val previous = directory.resolve("order.webm").apply { writeText("previous") }
        DemoApp().use { app ->
            assertThatThrownBy {
                app.recordDemo("order", options) { throw AssertionError("button has gone") }
            }.hasMessage("button has gone")

            assertThat(previous.readText()).isEqualTo("previous")
            assertThat(directory.listDirectoryEntries()).containsExactly(previous)

            // and the application can be recorded again
            app.recordDemo("order", options) { pause(100.milliseconds) }
            assertThat(previous.readText()).isNotEqualTo("previous")
        }
    }

    @Test
    fun `a failing script leaves a trace to diagnose it with`() {
        val trace = Path.of("traces", "DemoTests", "failed.zip")
        try {
            DemoApp().use { app ->
                assertThatThrownBy {
                    app.recordDemo("order", options) { throw AssertionError("button has gone") }
                }.hasMessage("button has gone")
                app.stopTest("DemoTests", "failed")
            }
            assertThat(trace).isNotEmptyFile()
        } finally {
            trace.deleteIfExists()
            trace.parent.deleteIfExists()
        }
    }

    @Test
    fun `the viewport is restored after recording`() {
        DemoApp().use { app ->
            val page = app.start().page
            val before = page.viewportSize()!!.let { it.width to it.height }
            app.recordDemo("viewport", options) {
                assertThat(page.viewportSize()!!.width).isEqualTo(1000)
            }
            assertThat(page.viewportSize()!!.let { it.width to it.height }).isEqualTo(before)
        }
    }

    @Test
    fun `refuses to record while the context records a video`() {
        val app = object : Application<DemoPage>() {
            override val defaultBaseUrl = DemoApp().defaultBaseUrl
            override fun getInitialApplicationPage(page: Page) = DemoPage(page)
            override fun modifyBrowserContext(defaultOptions: com.microsoft.playwright.Browser.NewContextOptions) =
                defaultOptions.setRecordVideoDir(directory.resolve("context"))!!
        }
        app.use {
            assertThatThrownBy { it.recordDemo("order", options) {} }.hasMessageContaining("VIDEO_DIR")
            assertThat(directory.resolve("order.webm").exists()).isFalse()
        }
    }
}
