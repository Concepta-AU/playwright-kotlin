# Demo Videos

A demo is a script that drives the real application through your page objects while recording a video with slides,
captions, an animated cursor and highlighted clicks. It is code: keep it next to the tests, and re-record it for each
product version.

## Writing one

```kotlin
@Tag("demo")
class CheckoutDemo : TestBase<SwagLabsApp>() {
    init {
        registerApplication(SwagLabsApp())
    }

    @Test
    fun checkout() {
        val inventory = getApplication().inventory()    // not in the video

        getApplication().recordDemo("checkout") {
            slide("Buying a product", version?.let { "Version $it" })

            val cart = caption("Add a product, then open the cart") {
                inventory.addProductToCartByIndex(0).goToCart()
            }

            title("Checking out")
            caption("Tell us where to send your order") {
                cart.startCheckout().setCheckoutInfo()
            }
        }
    }
}
```

This writes `demos/checkout.webm`. Recording starts on the page the browser is showing, so log in and set up data
before calling `recordDemo` unless the video should show it. The
[Swag Labs example](../examples/swaglabs/src/test/kotlin/au/concepta/playwright/swaglabs/CheckoutDemo.kt) has a complete
script.

| In the script | Shows |
|---|---|
| `slide(heading, description)` | A full-screen slide hiding the application |
| `title(heading, description)` | A title card over the blurred application |
| `caption(text) { ... }` | Text at the bottom while the actions run; returns their result |
| `caption(text)` | Text at the bottom, long enough to be read |
| `pause(duration)` | Nothing new, for the given time |

### Typing and dropdowns

Playwright's `fill` and `selectOption` set a value in one go, without moving the cursor. Use their counterparts in page
objects shared with demos:

| Instead of | Use | In a demo |
|---|---|---|
| `fill(text)` | `enterText(text)` | Clicks the input and types visibly |
| `selectOption(...)` | `chooseOption(label)` | Shows the options and moves the cursor to the one chosen |

```kotlin
fun setName(name: String) = apply { page.getByLabel("Name").enterText(name) }
fun setCountry(country: String) = apply { page.getByLabel("Country").chooseOption(country) }
```

In a test they do the same as the originals. The list of options is drawn by the library, as browsers show theirs
outside the page, where it is not recorded.

## Recording

Give demos their own Gradle task, and keep them out of `test`:

```kotlin
tasks.test {
    useJUnitPlatform { excludeTags("demo") }
}

tasks.register<Test>("recordDemos") {
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    useJUnitPlatform { includeTags("demo") }
    outputs.upToDateWhen { false }
}
```

```bash
DEMO_VERSION=2.1 BASE_URL=https://staging.example.com ./gradlew recordDemos
```

| Variable | Purpose | Default |
|---|---|---|
| `DEMO_DIR` | Directory the videos are written to | `demos` |
| `DEMO_VERSION` | Version being shown: a subdirectory for the videos, and `version` in scripts | none |

The [variables for tests](running-tests.md#environment-variables) apply as well, except `VIDEO_DIR`: a second recording
would shrink the picture, so `recordDemo` refuses to run with it.

The output is WebM. To convert it:

```bash
ffmpeg -i demos/checkout.webm -pix_fmt yuv420p demos/checkout.mp4
```

## Keeping demos up to date

* **Changes to the user interface** are usually fixed in the page objects, together with the tests.
* **A script that no longer matches the application fails**, like a test. The previous video is kept, and with
  `TestBase` a [trace](running-tests.md#trace-files) of the script is written.
* **Assert what the video claims.** A demo can call the same `assertXxx` and `checkXxx` methods as a test, so it cannot
  show a wrong result unnoticed.
* **Use fixed data.** Names from `uniqueName()` look odd in a video and change with each recording.

## Look and pace

Pass a `DemoOptions` to change the size, pace or colours. Share one between all demos, so they stay consistent:

```kotlin
val demoStyle = DemoOptions(width = 1920, height = 1080, background = "#003049", highlightColor = "#f77f00")

app.recordDemo("checkout", demoStyle) { /* ... */ }
```

## Limitations

* Only the application's first browser tab is recorded.
* There is no sound, zoom or transition between scenes. Add those in a video editor.
