package com.renamekk.convertor

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import com.renamekk.convertor.ui.ConvertorApp
import com.renamekk.convertor.ui.MainViewModel

/**
 * Single activity for the whole app.
 *
 * `configChanges` in the manifest keeps the open document alive across rotation, and the
 * ViewModel keeps it alive across anything else the system throws at us; the working copy
 * on disk plus the draft store cover process death.
 */
class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent { ConvertorApp(viewModel) }
        if (savedInstanceState == null) handleIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    /** Opens a document handed to us by "Open with", a file manager, mail or a messenger. */
    private fun handleIntent(intent: Intent?) {
        val uri: Uri? = when (intent?.action) {
            Intent.ACTION_VIEW, Intent.ACTION_EDIT -> intent.data
            Intent.ACTION_SEND -> IntentCompat.getStreamExtra(intent)
            else -> null
        }
        if (uri != null) viewModel.openUri(uri)
    }

    private object IntentCompat {
        fun getStreamExtra(intent: Intent): Uri? =
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(Intent.EXTRA_STREAM)
            }
    }
}
