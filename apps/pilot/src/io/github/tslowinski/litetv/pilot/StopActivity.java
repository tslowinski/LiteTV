package io.github.tslowinski.litetv.pilot;

import android.app.Activity;
import android.os.Bundle;
import android.widget.Toast;
import java.util.Collections;

/**
 * Force stop requested by the home screen (hold OK on a tile, "Zamknij aplikację").
 * Started with startActivityForResult so the caller is known; only the home screen is accepted.
 */
public class StopActivity extends Activity {
    static final String CALLER = "io.github.tslowinski.litetv";

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        String pkg = getIntent().getStringExtra("pkg");
        if (CALLER.equals(getCallingPackage()) && pkg != null && !pkg.equals(getPackageName())) {
            getSharedPreferences("closed", MODE_PRIVATE).edit().putLong(pkg, System.currentTimeMillis()).apply();
            if (SleepKeyService.forceStop(Collections.singletonList(pkg), false)) setResult(RESULT_OK);
            else Toast.makeText(this, "Włącz usługę LiteTV Pilot w ułatwieniach dostępu", Toast.LENGTH_LONG).show();
        }
        finish();
    }
}
