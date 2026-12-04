package com.tyranor.runtime.example;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.zone.ZoneOffsetTransition;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

/** A single game window uses one session and publishes immutable copies from the main thread. */
final class ExamplePlaytimeRecorder {
    private static final int MAX_BYTES = 4 * 1024 * 1024;
    private static final int MAX_RECORDS = 16_384;
    private static final int MAX_DAYS = 32_768;
    private static final long CHECKPOINT_MILLIS = 15_000L;
    private static final Executor WRITER = Executors.newSingleThreadExecutor();

    final String sessionId;
    final long wallStartedAtMillis;
    private final File gameDirectory;
    private final File fixtureParent;
    private final String fileName;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable checkpoint = this::checkpoint;
    private final TreeMap<Long, Long> days = new TreeMap<>();
    private String recordId;
    private long checkedAtElapsedMillis;
    private long durationMillis;

    ExamplePlaytimeRecorder(File gameDirectory, File fixtureParent, String packageName,
                            String sessionId, long wallStartedAtMillis) {
        this.gameDirectory = gameDirectory;
        this.fixtureParent = fixtureParent;
        this.fileName = packageName + ".tynplaytime";
        this.sessionId = sessionId;
        this.wallStartedAtMillis = wallStartedAtMillis;
    }

    void resume() {
        if (recordId != null) return;
        recordId = UUID.randomUUID().toString();
        checkedAtElapsedMillis = SystemClock.elapsedRealtime();
        durationMillis = 0L;
        days.clear();
        main.postDelayed(checkpoint, CHECKPOINT_MILLIS);
    }

    void pause() {
        if (recordId == null) return;
        main.removeCallbacks(checkpoint);
        publish();
        recordId = null;
    }

    private void checkpoint() {
        publish();
        main.postDelayed(checkpoint, CHECKPOINT_MILLIS);
    }

    private void publish() {
        long elapsed = SystemClock.elapsedRealtime();
        long delta = elapsed - checkedAtElapsedMillis;
        if (delta <= 0L) return;
        long wall = System.currentTimeMillis();
        attributeDays(wall, delta, ZoneId.systemDefault());
        checkedAtElapsedMillis = elapsed;
        durationMillis += delta;
        Snapshot snapshot = new Snapshot(recordId, durationMillis, wall, new TreeMap<>(days));
        WRITER.execute(() -> {
            try {
                write(snapshot);
            } catch (IOException | JSONException | RuntimeException failure) {
                Log.w("ExamplePlaytime", "Could not publish playtime checkpoint", failure);
            }
        });
    }

    private void attributeDays(long wall, long elapsed, ZoneId zone) {
        Instant end = Instant.ofEpochMilli(wall);
        Instant cursor = end.minusMillis(elapsed);
        while (cursor.isBefore(end)) {
            ZonedDateTime local = cursor.atZone(zone);
            Instant until = local.toLocalDate().plusDays(1).atStartOfDay().toInstant(local.getOffset());
            ZoneOffsetTransition transition = zone.getRules().nextTransition(cursor);
            if (transition != null && transition.getInstant().isBefore(until)) until = transition.getInstant();
            if (end.isBefore(until)) until = end;
            days.merge(local.toLocalDate().toEpochDay(), until.toEpochMilli() - cursor.toEpochMilli(), Long::sum);
            cursor = until;
        }
    }

    private void write(Snapshot snapshot) throws IOException, JSONException {
        if (!gameDirectory.equals(gameDirectory.getCanonicalFile())
            || !fixtureParent.equals(gameDirectory.getParentFile()) || !gameDirectory.isDirectory()) {
            throw new IOException("game directory changed");
        }
        Path target = gameDirectory.toPath().resolve(fileName);
        JSONArray original = readRecords(target);
        JSONArray records = new JSONArray();
        long latestOrder = 0L;
        long sessionOrder = 0L;
        int dayCount = snapshot.days.size();
        for (int index = 0; index < original.length(); index++) {
            JSONObject entry = original.getJSONObject(index);
            long order = entry.getLong("sessionOrderMillis");
            latestOrder = Math.max(latestOrder, order);
            if (sessionId.equals(entry.getString("sessionId"))) sessionOrder = order;
            if (snapshot.recordId.equals(entry.getString("recordId"))) continue;
            dayCount += entry.getJSONArray("days").length();
            records.put(entry);
        }
        if (records.length() >= MAX_RECORDS || dayCount > MAX_DAYS) {
            throw new IOException("playtime capacity reached");
        }
        if (sessionOrder == 0L) sessionOrder = Math.max(wallStartedAtMillis, Math.addExact(latestOrder, 1L));
        JSONArray daily = new JSONArray();
        for (Map.Entry<Long, Long> day : snapshot.days.entrySet()) {
            daily.put(new JSONObject().put("epochDay", day.getKey()).put("millis", day.getValue()));
        }
        records.put(new JSONObject().put("recordId", snapshot.recordId).put("sessionId", sessionId)
            .put("durationMillis", snapshot.durationMillis).put("sessionOrderMillis", sessionOrder)
            .put("wallStartedAtMillis", wallStartedAtMillis).put("endedAtMillis", snapshot.endedAtMillis)
            .put("days", daily));
        byte[] bytes = new JSONObject().put("version", 1).put("records", records)
            .toString().getBytes(StandardCharsets.UTF_8);
        if (bytes.length > MAX_BYTES) throw new IOException("playtime capacity reached");

        Path temporary = gameDirectory.toPath().resolve(fileName + ".tmp");
        if (Files.exists(temporary, LinkOption.NOFOLLOW_LINKS)) {
            if (!Files.isRegularFile(temporary, LinkOption.NOFOLLOW_LINKS)) throw new IOException("unsafe temporary file");
            Files.delete(temporary);
        }
        try (FileChannel channel = FileChannel.open(temporary, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
            ByteBuffer buffer = ByteBuffer.wrap(bytes);
            while (buffer.hasRemaining()) channel.write(buffer);
            channel.force(true);
        }
        Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
    }

    private static JSONArray readRecords(Path target) throws IOException, JSONException {
        if (Files.notExists(target, LinkOption.NOFOLLOW_LINKS)) return new JSONArray();
        if (!Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS)) throw new IOException("unsafe playtime file");
        try (InputStream input = Files.newInputStream(target, LinkOption.NOFOLLOW_LINKS)) {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int size;
            while ((size = input.read(buffer)) != -1) {
                if (size > MAX_BYTES - bytes.size()) throw new IOException("playtime capacity reached");
                bytes.write(buffer, 0, size);
            }
            JSONObject root = new JSONObject(new String(bytes.toByteArray(), StandardCharsets.UTF_8));
            if (!Integer.valueOf(1).equals(root.opt("version"))) throw new IOException("unknown playtime version");
            return root.getJSONArray("records");
        }
    }

    private static final class Snapshot {
        final String recordId;
        final long durationMillis;
        final long endedAtMillis;
        final Map<Long, Long> days;

        Snapshot(String recordId, long durationMillis, long endedAtMillis, Map<Long, Long> days) {
            this.recordId = recordId;
            this.durationMillis = durationMillis;
            this.endedAtMillis = endedAtMillis;
            this.days = days;
        }
    }
}
