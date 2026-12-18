package io.github.tslowinski.litetv.pilot;

import android.app.Activity;
import android.os.Bundle;
import android.widget.Toast;

/** Test entry (adb, needs DUMP): opens the recent-apps overlay menu, then finishes. */
public class TasksActivity extends Activity {
    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (!SleepKeyService.showTasksPanel()) {
            Toast.makeText(this, "Usługa LiteTV Pilot jest wyłączona w ułatwieniach dostępu", Toast.LENGTH_LONG).show();
        }
        finish();
    }
}
