package dev.miyabisun.subfeedbrowser

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.WindowInsets
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.TextView

/** Where the user tells the app the address of the list. */
class SettingsActivity : Activity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        setContentView(R.layout.settings)
        val settings = Settings(this)
        val input = findViewById<EditText>(R.id.feed_url)
        val invalid = findViewById<TextView>(R.id.invalid)
        if (state == null) input.setText(settings.feedUrl)

        fun save() {
            val url = feedUrl(input.text.toString())
            if (url == null) {
                invalid.visibility = View.VISIBLE
                return
            }
            settings.feedUrl = url
            Browser.of(this).feedSaved(url)
            // Land on the list, also when the app was not open behind this screen.
            startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP))
            finish()
        }
        findViewById<Button>(R.id.save).setOnClickListener { save() }
        val pipEnabled = findViewById<CheckBox>(R.id.pip_enabled)
        pipEnabled.isChecked = settings.pipEnabled
        pipEnabled.setOnCheckedChangeListener { _, checked -> settings.pipEnabled = checked }
        val notificationButton = findViewById<Button>(R.id.notification_permission)
        updateNotificationButton(notificationButton)
        notificationButton.setOnClickListener {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQUEST_NOTIFICATIONS)
        }
        findViewById<TextView>(R.id.version_info).text =
            getString(R.string.app_version_info, BuildConfig.VERSION_NAME)
        findViewById<Button>(R.id.check_update).setOnClickListener { AppUpdater.checkForUpdate(this) }
        input.doAfterTextChanged { invalid.visibility = View.GONE }
        input.setOnEditorActionListener { _, action, _ ->
            if (action == EditorInfo.IME_ACTION_DONE) save()
            action == EditorInfo.IME_ACTION_DONE
        }
        findViewById<View>(R.id.root).setOnApplyWindowInsetsListener { view, insets ->
            val types =
                WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or
                    WindowInsets.Type.ime()
            val inset = insets.getInsets(types)
            view.setPadding(inset.left, inset.top, inset.right, inset.bottom)
            WindowInsets.CONSUMED
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray,
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_NOTIFICATIONS) {
            updateNotificationButton(findViewById(R.id.notification_permission))
        }
    }

    private fun updateNotificationButton(button: Button) {
        val granted = checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        button.visibility = if (granted) View.GONE else View.VISIBLE
    }

    private companion object {
        const val REQUEST_NOTIFICATIONS = 100
    }
}

private fun EditText.doAfterTextChanged(action: () -> Unit) =
    addTextChangedListener(
        object : TextWatcher {
            override fun beforeTextChanged(
                text: CharSequence?,
                start: Int,
                count: Int,
                after: Int,
            ) = Unit

            override fun onTextChanged(
                text: CharSequence?,
                start: Int,
                before: Int,
                count: Int,
            ) = Unit

            override fun afterTextChanged(text: Editable?) = action()
        },
    )
