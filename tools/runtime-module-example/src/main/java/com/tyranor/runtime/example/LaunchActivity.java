package com.tyranor.runtime.example;

import android.app.Activity;
import android.app.KeyguardManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.PowerManager;
import android.provider.Settings;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import org.json.JSONObject;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.UUID;

/** Standalone protocol fixture; never writes outside its dedicated sample-game parent. */
public final class LaunchActivity extends Activity {
    private static final String FOLDER = "com.tyranor.runtime.extra.FOLDER_PATH";
    private static final String SETTINGS = "com.tyranor.runtime.extra.SETTINGS";
    private static final String SESSION_STATE = "playtimeSession";
    private static final String STARTED_AT_STATE = "playtimeStartedAt";
    private File gameDirectory;
    private String settingsJson;
    private TextView status;
    private ExamplePlaytimeRecorder playtime;
    private boolean resumed;
    private boolean awaitingStorage;
    private final BroadcastReceiver screenEvents = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (Intent.ACTION_SCREEN_OFF.equals(intent.getAction())) {
                if (playtime != null) playtime.pause();
            } else {
                updatePlaytime();
            }
        }
    };

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        awaitingStorage = !hasStorageAccess();
        settingsJson = getIntent().getStringExtra(SETTINGS);
        ScrollView scroll = new ScrollView(this);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        int padding = (int) (24 * getResources().getDisplayMetrics().density);
        content.setPadding(padding, padding, padding, padding);
        scroll.addView(content);
        setContentView(scroll);
        addButton(content, R.string.grant_access, () -> {
            if (Build.VERSION.SDK_INT >= 30 && !Environment.isExternalStorageManager()) {
                startActivity(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    Uri.parse("package:" + getPackageName())));
            } else if (Build.VERSION.SDK_INT < 30) {
                requestPermissions(new String[] { android.Manifest.permission.READ_EXTERNAL_STORAGE,
                    android.Manifest.permission.WRITE_EXTERNAL_STORAGE }, 1);
            }
        });
        try {
            String path = getIntent().getStringExtra(FOLDER);
            if (path == null) throw new IOException("missing folder");
            File supplied = new File(path);
            File parent = fixtureParent();
            File canonical = supplied.getCanonicalFile();
            if (!supplied.isAbsolute() || !parent.equals(canonical.getParentFile()) || !canonical.isDirectory()) {
                throw new IOException("outside example directory");
            }
            gameDirectory = canonical;
            String session = state == null ? null : state.getString(SESSION_STATE);
            long started = state == null ? 0L : state.getLong(STARTED_AT_STATE);
            ExamplePlaytimeRecorder recorder = new ExamplePlaytimeRecorder(gameDirectory, parent, getPackageName(),
                session == null ? UUID.randomUUID().toString() : session,
                started > 0L ? started : System.currentTimeMillis());
            IntentFilter filter = new IntentFilter(Intent.ACTION_SCREEN_OFF);
            filter.addAction(Intent.ACTION_SCREEN_ON);
            filter.addAction(Intent.ACTION_USER_PRESENT);
            if (Build.VERSION.SDK_INT >= 33) {
                registerReceiver(screenEvents, filter, Context.RECEIVER_NOT_EXPORTED);
            } else {
                registerReceiver(screenEvents, filter);
            }
            playtime = recorder;
            addText(content, getString(R.string.folder, gameDirectory.getPath()));
            addText(content, getString(R.string.received, settingsJson == null ? "(legacy)" : settingsJson));
            addButton(content, R.string.write_save, this::writeSave);
            addButton(content, R.string.read_save, this::readSave);
        } catch (Exception failure) {
            addText(content, getString(R.string.invalid_folder));
        }
        status = new TextView(this);
        content.addView(status);
        addButton(content, R.string.finish, this::finish);
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        updatePlaytime();
    }

    @Override protected void onPause() {
        resumed = false;
        if (playtime != null) playtime.pause();
        super.onPause();
    }

    @Override protected void onDestroy() {
        if (playtime != null) unregisterReceiver(screenEvents);
        super.onDestroy();
    }

    @Override protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        if (playtime == null) return;
        outState.putString(SESSION_STATE, playtime.sessionId);
        outState.putLong(STARTED_AT_STATE, playtime.wallStartedAtMillis);
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        updatePlaytime();
    }

    private void updatePlaytime() {
        if (!resumed) return;
        boolean storageGranted = hasStorageAccess();
        if (playtime == null) {
            if (awaitingStorage && storageGranted) {
                awaitingStorage = false;
                recreate();
            }
            return;
        }
        PowerManager power = getSystemService(PowerManager.class);
        KeyguardManager keyguard = getSystemService(KeyguardManager.class);
        if (storageGranted && power != null && power.isInteractive()
            && (keyguard == null || !keyguard.isKeyguardLocked())) {
            playtime.resume();
        } else {
            playtime.pause();
        }
    }

    private boolean hasStorageAccess() {
        return Build.VERSION.SDK_INT >= 30
            ? Environment.isExternalStorageManager()
            : checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE)
                == PackageManager.PERMISSION_GRANTED;
    }

    private File fixtureParent() throws IOException {
        return new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            "TyranorRuntimeExample").getCanonicalFile();
    }

    private File saveFile(boolean create) throws IOException {
        if (gameDirectory == null || !fixtureParent().equals(gameDirectory.getCanonicalFile().getParentFile())) {
            throw new IOException("game directory changed");
        }
        File saves = new File(gameDirectory, "saves");
        if (Files.isSymbolicLink(saves.toPath()) || !saves.getCanonicalFile().getParentFile().equals(gameDirectory)) {
            throw new IOException("unsafe save directory");
        }
        if (create && !saves.isDirectory() && !saves.mkdir()) throw new IOException("cannot create save directory");
        File result = new File(saves, "state.json");
        if (Files.isSymbolicLink(result.toPath())) throw new IOException("unsafe save file");
        return result;
    }

    private void writeSave() {
        try {
            JSONObject settings = new JSONObject();
            if (settingsJson != null) {
                JSONObject payload = new JSONObject(settingsJson);
                if (!Integer.valueOf(1).equals(payload.opt("version"))) throw new IOException("unsupported settings version");
                settings = payload.getJSONObject("values");
            }
            JSONObject save = new JSONObject().put("format", "tyranor-runtime-example")
                .put("settings", settings).put("writtenAt", System.currentTimeMillis());
            Files.write(saveFile(true).toPath(), save.toString(2).getBytes(StandardCharsets.UTF_8));
            status.setText(R.string.save_written);
        } catch (Exception failure) {
            status.setText(getString(R.string.save_failed, failure.getMessage()));
        }
    }

    private void readSave() {
        try {
            File file = saveFile(false);
            status.setText(file.isFile() ? new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8)
                : getString(R.string.save_empty));
        } catch (Exception failure) {
            status.setText(getString(R.string.save_failed, failure.getMessage()));
        }
    }

    private void addText(LinearLayout parent, String text) {
        TextView view = new TextView(this);
        view.setTextIsSelectable(true);
        view.setText(text);
        parent.addView(view);
    }

    private void addButton(LinearLayout parent, int title, Runnable action) {
        Button button = new Button(this);
        button.setText(title);
        button.setOnClickListener(view -> action.run());
        parent.addView(button);
    }
}
