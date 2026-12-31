package au.concepta.playwright.swaglabs

import au.concepta.playwright.TestBase
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

/** Records `demos/checkout.webm`. Run with `./gradlew recordDemos`. */
@Tag("demo")
class CheckoutDemo : TestBase<SwagLabsApp>() {
    init {
        registerApplication(SwagLabsApp())
    }

    @Test
    fun checkout() {
        val app = getApplication()
        val login = app.start()

        app.recordDemo("checkout") {
            slide("Buying a product", version?.let { "Swag Labs $it" } ?: "Swag Labs")

            val inventory = caption("Sign in with your user name and password") {
                login.loginAs("standard_user")
            }

            title("Choosing products", "Add as many as you like")
            caption("Sort by price to find a bargain") {
                inventory.selectSortOrder("Price (low to high)")
            }
            val cart = caption("Add products, then open the cart") {
                inventory
                    .addProductToCartByIndex(0)
                    .addProductToCartByIndex(1)
                    .goToCart()
            }

            title("Checking out")
            val overview = caption("Tell us where to send your order") {
                cart.startCheckout().setCheckoutInfo(firstName = "Jane", lastName = "Smith", zipCode = "4000")
            }
            val complete = caption("Review the order and finish") {
                overview
                    .checkOverviewItems { assertThat(it).hasSize(2) }
                    .finishCheckout()
            }
            caption("That's it - your order is on its way") { complete.assertOrderComplete() }

            slide("Thanks for watching")
        }
    }
}
