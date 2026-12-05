package app.tvphotos

import android.app.Activity
import android.content.Intent
import android.widget.Toast

/** Shared handling for errors from Google calls. */
fun Activity.handleError(e: Throwable) {
    when (e) {
        is SignInRequiredException -> {
            Toast.makeText(this, e.message, Toast.LENGTH_LONG).show()
            startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP))
            finish()
        }
        is SessionExpiredException -> {
            Toast.makeText(this, e.message, Toast.LENGTH_LONG).show()
            App.instance.items.clear()
            startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP))
            finish()
        }
        else -> Toast.makeText(this, e.message ?: e.toString(), Toast.LENGTH_LONG).show()
    }
}
