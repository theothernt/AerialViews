package com.neilturner.aerialviews.ui

import android.content.Intent
import android.os.Bundle
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.fragment.app.commit
import androidx.lifecycle.lifecycleScope
import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat
import com.neilturner.aerialviews.R
import com.neilturner.aerialviews.databinding.MainActivityBinding
import com.neilturner.aerialviews.models.prefs.GeneralPrefs
import com.neilturner.aerialviews.ui.helpers.PreferenceHelper
import com.neilturner.aerialviews.ui.helpers.SavedStateHelper
import com.neilturner.aerialviews.ui.helpers.UpdatePrompt
import com.neilturner.aerialviews.ui.screensaver.TestActivity
import com.neilturner.aerialviews.ui.settings.ImportExportFragment
import com.neilturner.aerialviews.updates.UpdateFeature
import kotlinx.coroutines.launch
import timber.log.Timber

class MainActivity :
    AppCompatActivity(),
    PreferenceFragmentCompat.OnPreferenceStartFragmentCallback {
    private lateinit var binding: MainActivityBinding
    private lateinit var resultLauncher: ActivityResultLauncher<Intent>
    private var fromScreensaver = false

    // A launch intent that opens a settings backup is handled once. Every resume used to add
    // another import screen to the back stack, and saved state has to fit in one Binder
    // transaction, so a stack that grows with each resume eventually stops the activity.
    private var launchIntentHandled = false

    override fun onCreate(savedInstanceState: Bundle?) {
        val state = SavedStateHelper.dropUnreadable(savedInstanceState)
        super.onCreate(state)
        binding = MainActivityBinding.inflate(layoutInflater)
        setContentView(binding.root)

        if (state == null) {
            supportFragmentManager.commit {
                replace(binding.container.id, MainFragment())
            }
        } else {
            title = state.getCharSequence("TITLE_TAG")
        }

        // A restored back stack already holds the import screen if the launch intent asked for it
        launchIntentHandled = state != null

        supportFragmentManager.addOnBackStackChangedListener {
            if (supportFragmentManager.backStackEntryCount == 0) {
                setTitle(R.string.app_name)
            }
        }

        supportActionBar?.setDisplayHomeAsUpEnabled(false)

        resultLauncher =
            registerForActivityResult(
                ActivityResultContracts.StartActivityForResult(),
            ) { result ->
                if (result.resultCode == RESULT_OK) {
                    val exitApp = result.data?.getBooleanExtra("exit_app", false)
                    Timber.i("Exit app now? $exitApp")
                    if (exitApp == true) {
                        fromScreensaver = false
                        finishAndRemoveTask()
                    } else {
                        fromScreensaver = true
                    }
                }
            }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        launchIntentHandled = false
    }

    override fun onResume() {
        super.onResume()
        lifecycleScope.launch {
            val startedScreensaver = handleCustomLaunching()
            if (!startedScreensaver && UpdateFeature.ENABLED) {
                UpdatePrompt.check(this@MainActivity, manual = false)
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putCharSequence("TITLE_TAG", title)
        SavedStateHelper.logSize(
            "MainActivity",
            outState,
            "(back stack ${supportFragmentManager.backStackEntryCount}, fragments ${supportFragmentManager.fragments.size})",
        )
    }

    private fun handleCustomLaunching(): Boolean {
        val fromAppRestart = intent.getBooleanExtra("from_app_restart", false) // Check if app was restarted by user (language change)
        val hasIntentUri = intent.data != null // Check if app was started from intent
        // && (intent.type == "application/avsettings" || intent.type == "text/avsettings")
        val hasValidIntentAndData = hasIntentUri && intent.action == Intent.ACTION_VIEW
        val shouldExitApp =
            GeneralPrefs.startScreensaverOnLaunch &&
                PreferenceHelper.isExitToSettingSet() &&
                !hasIntentUri &&
                !fromAppRestart &&
                !fromScreensaver

        Timber.i(
            "isExitToSettingSet: ${PreferenceHelper.isExitToSettingSet()}, fromScreensaver:$fromScreensaver fromAppRestart:$fromAppRestart, hasIntentUri:$hasIntentUri, startScreensaverOnLaunch:${GeneralPrefs.startScreensaverOnLaunch}",
        )

        if (shouldExitApp) {
            startScreensaver()
            return true
        } else if (hasValidIntentAndData && !launchIntentHandled) {
            launchIntentHandled = true
            val bundle =
                Bundle().apply {
                    putParcelable("dataUri", intent.data)
                }
            supportFragmentManager.commit {
                replace(
                    binding.container.id,
                    ImportExportFragment().apply {
                        arguments = bundle
                    },
                ).addToBackStack(null)
            }
        }
        fromScreensaver = false
        return false
    }

    fun startScreensaver() {
        fromScreensaver = false
        try {
            val intent = Intent(this, TestActivity::class.java)
            resultLauncher.launch(intent)
        } catch (ex: Exception) {
            Timber.e(ex)
        }
    }

    override fun onSupportNavigateUp(): Boolean {
        if (supportFragmentManager.popBackStackImmediate()) {
            return true
        }
        return super.onSupportNavigateUp()
    }

    override fun onPreferenceStartFragment(
        caller: PreferenceFragmentCompat,
        pref: Preference,
    ): Boolean {
        val fragment =
            supportFragmentManager.fragmentFactory
                .instantiate(
                    classLoader,
                    pref.fragment.toString(),
                ).apply {
                    arguments = pref.extras
                }

        supportFragmentManager
            .commit {
                setCustomAnimations(
                    R.anim.slide_in,
                    R.anim.fade_out,
                    R.anim.fade_in,
                    R.anim.slide_out,
                )
                replace(binding.container.id, fragment)
                    .addToBackStack(null)
            }.apply {
                title = pref.title
            }

        return true
    }
}
