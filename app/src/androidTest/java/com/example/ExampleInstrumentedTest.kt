package com.example

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.model.RuntimeConfig
import com.example.runtime.BootstrapMode
import com.example.runtime.RuntimeConfigLoader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ExampleInstrumentedTest {

    @Test
    fun appContextAndStudioBootstrapAreValid() {
        val appContext = InstrumentationRegistry.getInstrumentation().targetContext
        assertEquals(BuildConfig.APPLICATION_ID, appContext.packageName)
        assertEquals("HTML APK Studio", appContext.getString(R.string.app_name))

        val mode = RuntimeConfigLoader.resolveBootstrapMode(appContext)
        assertTrue("Expected BootstrapMode.Studio in Studio APK", mode is BootstrapMode.Studio)
    }

    @Test
    fun runtimeConfigParseStrictFailsClosed() {
        assertTrue(RuntimeConfig.parseStrict("{invalid-json").isFailure)
        assertTrue(RuntimeConfig.parseStrict("""{"mode":"studio"}""").isFailure)
    }
}
