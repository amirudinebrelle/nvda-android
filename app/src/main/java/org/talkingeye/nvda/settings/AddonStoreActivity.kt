package org.talkingeye.nvda.settings

import android.content.res.Configuration
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import org.talkingeye.nvda.R

/**
 * NVDA's add-on store window as its own activity.
 *
 * It is opened from the add-on manager screen, which is where NVDA keeps the local install and
 * the store's entry point together. The four tabs, the data and the actions live in
 * [AddonStoreScreen]; this activity only owns the window and the Back behaviour.
 */
class AddonStoreActivity : AppCompatActivity() {

    private lateinit var screen: AddonStoreScreen

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = getString(R.string.nvda_store_title)
        screen = AddonStoreScreen(this)
        setContentView(screen.createView())
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        setContentView(screen.createView())
    }

    /** Back leaves the details pane first, then the window, as on NVDA's store. */
    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (!screen.handleBack()) super.onBackPressed()
    }
}
