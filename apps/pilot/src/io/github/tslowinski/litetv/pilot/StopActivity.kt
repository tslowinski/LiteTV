package io.github.tslowinski.litetv.pilot

import android.app.Activity
import android.os.Bundle
import android.widget.Toast

/**
 * Force stop requested by the home screen (hold OK on a tile, "Zamknij aplikację").
 * Started with startActivityForResult so the caller is known; only the home screen is accepted.
 */
class StopActivity : Activity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val pkg = intent.getStringExtra("pkg")
        if (CALLER == callingPackage && pkg != null && pkg != packageName) {
            getSharedPreferences("closed", MODE_PRIVATE).edit().putLong(pkg, System.currentTimeMillis()).apply()
            if (SleepKeyService.forceStop(listOf(pkg), false)) setResult(RESULT_OK)
            else Toast.makeText(this, "Włącz usługę LiteTV Pilot w ułatwieniach dostępu", Toast.LENGTH_LONG).show()
        }
        finish()
    }

    companion object {
        const val CALLER = "io.github.tslowinski.litetv"
    }
}
