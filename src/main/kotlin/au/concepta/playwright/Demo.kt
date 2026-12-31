@file:Suppress("unused", "MemberVisibilityCanBePrivate")

package au.concepta.playwright

import com.microsoft.playwright.Locator
import com.microsoft.playwright.Page
import com.microsoft.playwright.Screencast
import com.microsoft.playwright.options.BoundingBox
import com.microsoft.playwright.options.ScreencastActionStyle
import com.microsoft.playwright.options.ScreencastCursor
import com.microsoft.playwright.options.SelectOption
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * How [Application.recordDemo] records: where the video goes, how large it is, how fast it plays and what it looks like.
 *
 * Keep one instance per project and pass it to every demo, so that a change of pace or colour is made once and
 * applied to all of them by re-recording.
 */
data class DemoOptions(
    /** Directory the videos are written to. Defaults to the `DEMO_DIR` environment variable, or `demos`. */
    val directory: Path = Path.of(System.getenv("DEMO_DIR") ?: "demos"),
    /**
     * The product version being shown. Defaults to the `DEMO_VERSION` environment variable.
     *
     * If set, videos go into a subdirectory of that name, so recording a new version keeps the videos of the old
     * one. Scripts can show it, using [Demo.version].
     */
    val version: String? = System.getenv("DEMO_VERSION")?.takeIf { it.isNotBlank() },
    /** Width of the video, and of the browser's viewport while recording. */
    val width: Int = 1280,
    /** Height of the video, and of the browser's viewport while recording. */
    val height: Int = 720,
    /** How long each click or other action takes: the cursor moves to the target, which is highlighted on arrival. */
    val actionDuration: Duration = 900.milliseconds,
    /** Delay between the characters typed by [enterText]. */
    val typingDelay: Duration = 60.milliseconds,
    /** How long a [Demo.slide] or [Demo.title] is shown unless the script says otherwise. */
    val titleDuration: Duration = 3.seconds,
    /** How long a [Demo.caption] is shown before its actions start, and again after they finish. */
    val captionPause: Duration = 1.seconds,
    /** How long the options of a dropdown are shown before [chooseOption] picks one. */
    val optionsPause: Duration = 600.milliseconds,
    /** CSS colour highlighting the target of an action. */
    val highlightColor: String = "#ff8a00",
    /** CSS background of slides and captions. */
    val background: String = "#14213d",
    /** CSS text colour of slides and captions. */
    val foreground: String = "#ffffff",
)

/**
 * The script side of a recording: titles, captions and pauses around the interactions with the application.
 *
 * Received by the block passed to [Application.recordDemo]. The interactions themselves are ordinary page object
 * calls - the recording shows a cursor moving to each target and highlights it.
 */
class Demo internal constructor(
    /** The page being recorded, for anything the page objects do not cover. */
    val page: Page,
    private val options: DemoOptions,
) {
    /** The product version being recorded, if known - see [DemoOptions.version]. */
    val version: String? get() = options.version

    /** Show a full-screen slide, hiding the application. */
    fun slide(heading: String, description: String? = null, duration: Duration = options.titleDuration) {
        val details = description?.let { "<div style='margin-top:4vh;font-size:3.5vh;opacity:.8'>${escapeHtml(it)}</div>" }.orEmpty()
        overlay(
            "<div style='position:fixed;inset:0;display:flex;flex-direction:column;align-items:center;" +
                    "justify-content:center;line-height:1.2;padding:10vh;text-align:center;$colors'>" +
                    "<div style='font-size:8vh;font-weight:bold'>${escapeHtml(heading)}</div>$details</div>"
        ) { pause(duration) }
    }

    /** Show a title card in front of the application, which stays visible but blurred. */
    fun title(heading: String, description: String? = null, duration: Duration = options.titleDuration) {
        val chapter = Screencast.ShowChapterOptions().setDuration(duration.toMillis())
        description?.let { chapter.setDescription(it) }
        liftCurtain()
        page.screencast().showChapter(heading, chapter)
    }

    /**
     * Show [text] at the bottom of the screen while [actions] run, and return their result.
     *
     * The caption appears before the first action and stays after the last one, for long enough to be read.
     */
    fun <R> caption(text: String, actions: () -> R): R = overlay(
        "<div style='position:fixed;left:0;right:0;bottom:5vh;text-align:center'>" +
                "<span style='display:inline-block;max-width:80vw;padding:1.5vh 3vh;border-radius:1vh;" +
                "font-size:3.5vh;$colors'>${escapeHtml(text)}</span></div>"
    ) {
        val shown = TimeSource.Monotonic.markNow()
        pause(options.captionPause)
        val result = actions()
        pause(maxOf(options.captionPause, READING_TIME_PER_CHARACTER * text.length - shown.elapsedNow()))
        result
    }

    /** Show [text] at the bottom of the screen for long enough to be read, without doing anything. */
    fun caption(text: String) = caption(text) {}

    /** Keep recording for [duration] without doing anything. */
    fun pause(duration: Duration) {
        liftCurtain()
        page.waitForTimeout(duration.toMillis())
    }

    private val colors get() = "background:${options.background};color:${options.foreground};font-family:sans-serif"

    private fun <R> overlay(html: String, block: () -> R): R = page.screencast().showOverlay(html).use {
        liftCurtain()
        block()
    }

    private var curtain: AutoCloseable? = null

    /**
     * Cover the application, so that the video does not open - and get its thumbnail - with a glimpse of it before
     * the first slide. It fades by itself, for a script that starts with an interaction instead.
     */
    internal fun lowerCurtain() {
        curtain = page.screencast().showOverlay(
            "<style>@keyframes demo-curtain { to { opacity: 0 } }</style>" +
                    "<div style='position:fixed;inset:0;background:${options.background};" +
                    "animation:demo-curtain .3s .6s forwards'></div>"
        )
    }

    private fun liftCurtain() {
        curtain?.close()
        curtain = null
    }

    internal fun showActions(duration: Duration = options.actionDuration) {
        page.screencast().showActions(
            Screencast.ShowActionsOptions()
                .setCursor(ScreencastCursor.POINTER)
                .setDuration(duration.toMillis())
                .setStyle(
                    ScreencastActionStyle()
                        // by default the title spells out the locator, which means nothing to a viewer
                        .setTitle("display:none")
                        .setHighlight("outline:3px solid ${options.highlightColor};${appearOnArrival(duration)}")
                        .setPoint(
                            "background:${options.highlightColor};width:32px;height:32px;border-radius:50%;" +
                                    appearOnArrival(duration)
                        )
                )
        )
    }

    /**
     * CSS holding a highlight back until the cursor has arrived, and fading it by the time the action happens.
     *
     * By itself Playwright shows it while the cursor is still on its way. The delay is a variable of its stylesheet,
     * the opacity applies until its animation starts.
     */
    private fun appearOnArrival(duration: Duration): String {
        // as Playwright times the movement
        val travel = (duration * 0.6).coerceIn(80.milliseconds, 400.milliseconds).coerceAtMost(duration)
        return "opacity:0;--pw-fade-delay:${travel.inWholeMilliseconds}ms;" +
                "animation-duration:${(duration - travel).inWholeMilliseconds}ms"
    }

    /** Run [block] without announcing its actions, for those following one that already has been. */
    private fun unannounced(block: () -> Unit) {
        showActions(Duration.ZERO)
        try {
            block()
        } finally {
            showActions()
        }
    }

    /**
     * Choose an option the way a user would. The browser draws the list of a dropdown outside the page, where it is
     * not recorded, so this draws one of its own.
     */
    internal fun choose(target: Locator, label: String) {
        // not a click, which would open the browser's list
        target.hover()
        val dropdown = Dropdown.of(target)
        val chosen = dropdown?.labels?.indexOf(label) ?: -1
        if (dropdown != null && chosen >= 0) {
            val list = dropdown.listAround(chosen, page.viewportSize()?.height ?: options.height)
            overlay(list.html(options.highlightColor)) {
                pause(options.optionsPause)
                page.mouse().move(list.x + minOf(list.width / 2, 60.0), list.centreOf(chosen))
            }
        }
        unannounced { target.selectByLabel(label) }
    }

    internal fun type(target: Locator, text: String) {
        target.click()
        if (text.isEmpty() || target.getAttribute("type")?.lowercase() in NOT_TYPED_INTO) {
            target.fill(text)
            return
        }
        target.selectText()
        // the click has already announced the field, so do not hold up the typing to announce it again
        unannounced {
            target.pressSequentially(
                text, Locator.PressSequentiallyOptions().setDelay(options.typingDelay.toMillis())
                    // the timeout covers the whole text, which at a viewer's pace can exceed the default
                    .setTimeout(TYPING_TIMEOUT.toMillis() + options.typingDelay.toMillis() * text.length)
            )
        }
    }

    internal companion object {
        /** The demos being recorded, so that [enterText] can tell whether anyone is watching. */
        private val recording = ConcurrentHashMap<Page, Demo>()

        private val READING_TIME_PER_CHARACTER = 60.milliseconds
        private val CURTAIN_CAPTURE = 200.milliseconds
        private val TYPING_TIMEOUT = 10.seconds

        /** Input types whose value is not what a user would type, so it has to be set in one go. */
        private val NOT_TYPED_INTO = setOf("date", "datetime-local", "month", "week", "time", "color", "range")

        fun of(page: Page): Demo? = recording[page]

        /**
         * Record [script] on [page]. See [Application.recordDemo].
         *
         * [releaseScreencast] has to stop anything else capturing the page, such as the screenshots of a trace.
         */
        fun record(
            page: Page, name: String, options: DemoOptions, releaseScreencast: () -> Unit, script: Demo.() -> Unit,
        ): Path {
            check(!recording.containsKey(page)) { "A demo is already being recorded on this page." }
            // both would scale the one screencast the browser provides, leaving the demo a fraction of its frame
            check(page.video() == null) {
                "Cannot record a demo while the browser context records a video - unset VIDEO_DIR."
            }
            val directory = options.directory.resolve(options.version.orEmpty()).toAbsolutePath()
            val target = directory.resolve("$name.webm")
            val partial = directory.resolve("$name.partial.webm")
            Files.createDirectories(target.parent)

            val originalViewport = page.viewportSize()
            val demo = Demo(page, options)
            try {
                page.setViewportSize(options.width, options.height)
                demo.lowerCurtain()
                // A recording opens with the last frame captured before it, so let a running trace see the curtain
                page.waitForTimeout(CURTAIN_CAPTURE.toMillis())
                releaseScreencast()
                page.screencast().start(
                    Screencast.StartOptions().setPath(partial).setSize(options.width, options.height).setQuality(100)
                ).use {
                    recording[page] = demo
                    demo.showActions()
                    demo.script()
                }
                Files.move(partial, target, StandardCopyOption.REPLACE_EXISTING)
            } finally {
                runCatching { demo.liftCurtain() }
                recording.remove(page)
                Files.deleteIfExists(partial)
                originalViewport?.let { page.setViewportSize(it.width, it.height) }
            }
            println("Recorded demo: $target")
            return target
        }
    }
}

/**
 * Replace the content of an input with [text], typing it visibly if a demo is being recorded.
 *
 * In a test this is the same as [Locator.fill]. While [Application.recordDemo] is recording, it moves the cursor to
 * the input, clicks it and types one character at a time. Use it instead of `fill` in page objects shared between
 * tests and demos.
 */
fun Locator.enterText(text: String) {
    val demo = Demo.of(page())
    if (demo == null) fill(text) else demo.type(this, text)
}

/**
 * Choose the option called [label] in a `select` element, showing its options if a demo is being recorded.
 *
 * In a test this is the same as [Locator.selectOption] by label. While [Application.recordDemo] is recording, it moves
 * the cursor to the dropdown, shows the list of options and moves on to the chosen one. Use it instead of
 * `selectOption` in page objects shared between tests and demos.
 */
fun Locator.chooseOption(label: String) {
    val demo = Demo.of(page())
    if (demo == null) selectByLabel(label) else demo.choose(this, label)
}

private fun Locator.selectByLabel(label: String) {
    selectOption(SelectOption().setLabel(label))
}

/** What is needed to draw the list of a `select` element. */
private class Dropdown(
    val labels: List<String>,
    private val selected: Int,
    private val box: BoundingBox,
    private val fontSize: Double,
    private val fontFamily: String,
) {
    /** The part of the list that is drawn: [rows] are indexes into [labels]. */
    inner class OptionList(private val rows: IntRange, private val y: Double, private val rowHeight: Double) {
        val x = box.x
        val width = box.width

        fun centreOf(index: Int) = y + (index - rows.first + 0.5) * rowHeight

        fun html(highlightColor: String) = rows.joinToString(
            separator = "",
            prefix = "<div style=\"position:fixed;left:${x}px;top:${y}px;min-width:${width}px;box-sizing:border-box;" +
                    "background:#fff;color:#222;outline:1px solid #999;box-shadow:0 4px 12px rgba(0,0,0,.3);" +
                    "font-size:${fontSize}px;font-family:${escapeHtml(fontFamily)}\">",
            postfix = "</div>",
        ) {
            val background = if (it == selected) "background:color-mix(in srgb, $highlightColor 25%, #fff);" else ""
            "<div style='height:${rowHeight}px;line-height:${rowHeight}px;padding:0 ${fontSize / 2}px;" +
                    "white-space:nowrap;$background'>${escapeHtml(labels[it])}</div>"
        }
    }

    /** Place the list below the element, or above if there is more room, showing the rows around [index] that fit. */
    fun listAround(index: Int, viewportHeight: Int): OptionList {
        val rowHeight = fontSize * 1.8
        val below = viewportHeight - (box.y + box.height)
        val wanted = labels.size * rowHeight
        val isBelow = wanted <= below || below >= box.y
        val fitting = ((if (isBelow) below else box.y) / rowHeight).toInt().coerceIn(1, labels.size)
        val first = (index - fitting / 2).coerceIn(0, labels.size - fitting)
        val top = if (isBelow) box.y + box.height else box.y - fitting * rowHeight
        return OptionList(first until first + fitting, top, rowHeight)
    }

    companion object {
        /** Read the dropdown shown by [element], or null if it is a list whose options are visible already. */
        fun of(element: Locator): Dropdown? {
            val box = element.boundingBox() ?: return null
            val read = element.evaluate(
                """e => {
                    if (!(e instanceof HTMLSelectElement) || e.multiple || e.size > 1) return null;
                    const style = getComputedStyle(e);
                    const shown = [...e.options].filter(o => !o.hidden);
                    return {
                        labels: shown.map(o => o.label.trim().replace(/\s+/g, ' ')),
                        selected: shown.indexOf(e.selectedOptions[0]),
                        fontSize: parseFloat(style.fontSize),
                        fontFamily: style.fontFamily,
                    };
                }"""
            ) as Map<*, *>? ?: return null
            return Dropdown(
                labels = (read["labels"] as List<*>).map { it as String },
                selected = (read["selected"] as Number).toInt(),
                box = box,
                fontSize = (read["fontSize"] as Number).toDouble(),
                fontFamily = read["fontFamily"] as String,
            )
        }
    }
}

private fun Duration.toMillis() = inWholeMilliseconds.toDouble()

private fun escapeHtml(text: String) = text
    .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;")
