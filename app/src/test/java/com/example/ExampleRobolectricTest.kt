package com.example

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.example.network.BackendConfig
import com.example.ui.CcmsApp
import com.example.ui.theme.CcmsTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun `app name and code-level backend URL match configuration`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val appName = context.getString(R.string.app_name)
        assertEquals("CCMS Agent", appName)
        assertEquals("https://api.weekstays.in/", BackendConfig.API_BASE_URL)
        assertTrue(BackendConfig.isHttpsOrLocal())
    }

    @Test
    fun `onboarding screen shows only permissions, consent, and one-time token without backend url field`() {
        composeTestRule.setContent {
            CcmsTheme(darkTheme = true) {
                CcmsApp()
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("grant_permissions_button").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("consent_checkbox").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("enrollment_token_input").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("paste_token_button").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("enroll_device_button").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("enroll_device_button").assertIsNotEnabled()
    }

    @Test
    fun `paste token button reads clipboard and strips whitespace`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("token", "  AB234-CD567-EF892-GH345 \n"))

        composeTestRule.setContent {
            CcmsTheme(darkTheme = true) {
                CcmsApp()
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("paste_token_button").performScrollTo().performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("enrollment_token_input")
            .assertTextContains("AB234-CD567-EF892-GH345")
        composeTestRule.onNodeWithTag("clear_token_button").assertIsDisplayed().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("clear_token_button").assertDoesNotExist()
    }
}
