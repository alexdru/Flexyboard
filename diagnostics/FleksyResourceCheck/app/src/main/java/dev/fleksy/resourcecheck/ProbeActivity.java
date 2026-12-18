package dev.fleksy.resourcecheck;

import android.app.Activity;
import android.os.Bundle;
import android.widget.TextView;
import com.syntellia.fleksy.api.FleksyAPI;
import com.syntellia.fleksy.api.FLKey;
import com.syntellia.fleksy.api.FLUserWordManager;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONObject;

/** Local file compatibility probe. It never registers as a keyboard or sends network requests. */
public final class ProbeActivity extends Activity {
    private static final Set<String> PACKS = Set.of(
        "beta-en-US.jet", "legacy-en-US.jet", "legacy-ru-RU.jet", "preview-ru-RU.jet");
    private TextView output;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        output = new TextView(this);
        output.setTextSize(18);
        output.setPadding(32, 96, 32, 48);
        output.setText("Fleksy resource compatibility check\n\nThis is a diagnostic app, not a keyboard.");
        setContentView(output);
        String pack = getIntent().getStringExtra("pack");
        if (pack == null) pack = "beta-en-US.jet";
        if (!PACKS.contains(pack)) {
            output.append("\nUnknown sample.");
            return;
        }
        final String selected = pack;
        boolean legacyEngine = getIntent().getBooleanExtra("legacyEngine", false);
        System.setProperty("fleksy.engine", legacyEngine ? "FleksyLegacy" : "Fleksy");
        new Thread(() -> check(selected), "resource-check").start();
    }

    private void save(String pack, JSONObject report) throws Exception {
        File destination = new File(getFilesDir(), pack + ".report.json");
        File temporary = new File(getFilesDir(), pack + ".report.tmp");
        try (FileOutputStream stream = new FileOutputStream(temporary)) {
            stream.write(report.toString(2).getBytes(StandardCharsets.UTF_8));
        }
        if (!temporary.renameTo(destination)) throw new IllegalStateException("Cannot store report");
    }

    private static JSONObject page(FleksyAPI engine, String step) throws Exception {
        int id = engine.getActiveKeyboardID();
        JSONArray keys = new JSONArray();
        FLKey[] buttons = engine.getButtonsForKeyboard(id);
        if (buttons != null) {
            for (FLKey key : buttons) {
                FLKey hit = engine.getNearestKey(key.x, key.y, id);
                keys.put(new JSONObject().put("id", key.id).put("type", key.buttonType)
                    .put("labels", key.labels == null ? JSONObject.NULL : new JSONArray(key.labels))
                    .put("x", key.x).put("y", key.y).put("width", key.width).put("height", key.height)
                    .put("nearest", hit == null ? JSONObject.NULL : hit.id));
            }
        }
        return new JSONObject().put("step", step).put("keyboardId", id).put("keys", keys);
    }

    private static boolean tapType(FleksyAPI engine, int... types) {
        FLKey[] keys = engine.getButtonsForKeyboard(engine.getActiveKeyboardID());
        if (keys == null) return false;
        for (int type : types) {
            for (FLKey key : keys) {
                if (key.buttonType != type) continue;
                engine.sendTap(key.x, key.y, key.x, key.y, 0);
                return true;
            }
        }
        return false;
    }

    private void check(String pack) {
        JSONObject report = new JSONObject();
        try {
            File sample = new File(getFilesDir(), pack);
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (InputStream input = getAssets().open("packs/" + pack);
                 FileOutputStream target = new FileOutputStream(sample)) {
                byte[] bytes = new byte[65536];
                int count;
                while ((count = input.read(bytes)) != -1) {
                    target.write(bytes, 0, count);
                    digest.update(bytes, 0, count);
                }
            }
            StringBuilder sha = new StringBuilder();
            for (byte value : digest.digest()) sha.append(String.format("%02x", value & 255));
            report.put("pack", pack);
            report.put("engineLibrary", System.getProperty("fleksy.engine", "Fleksy"));
            report.put("sha256", sha.toString());
            report.put("size", sample.length());
            report.put("stage", "before_native_version");
            save(pack, report);
            String version = FleksyAPI.getLanguagePackVersion(sample.getAbsolutePath());
            report.put("version", version == null ? JSONObject.NULL : version);
            report.put("stage", "before_native_validation");
            save(pack, report);
            report.put("valid", FleksyAPI.isValidLanguagePack(sample.getAbsolutePath()));
            report.put("stage", "before_native_layouts");
            save(pack, report);
            String[] layouts = FleksyAPI.getKeyboardNamesPath(sample.getAbsolutePath(), false);
            report.put("layouts", layouts == null ? JSONObject.NULL : new JSONArray(layouts));
            if (getIntent().getBooleanExtra("engine", false) && report.getBoolean("valid")) {
                report.put("stage", "before_engine_init");
                save(pack, report);
                ProbeListener listener = new ProbeListener();
                FLUserWordManager userWords = new FLUserWordManager(false);
                String layout = getIntent().getStringExtra("layoutName");
                if (layout == null) layout = pack.contains("ru-RU") ? "Russian" : "QWERTY";
                File stateDir = new File(getFilesDir(), pack + "-state");
                if (!stateDir.isDirectory() && !stateDir.mkdirs()) {
                    throw new IllegalStateException("Cannot create engine state directory");
                }
                JSONObject engineSettings = new JSONObject();
                if (getIntent().getBooleanExtra("legacyLayout", false)) {
                    engineSettings.put("useLegacyLayout", true);
                    engineSettings.put("FleksyLayout", 5);
                }
                if (getIntent().hasExtra("layoutVariant")) {
                    engineSettings.put("FleksyLayout", getIntent().getIntExtra("layoutVariant", 5));
                }
                boolean geometry = getIntent().getBooleanExtra("geometry", false);
                if (geometry) {
                    engineSettings.put("useCaseSensitiveLayout", getIntent().getBooleanExtra("caseSensitive", true));
                    report.put("legacyNames", new JSONArray(FleksyAPI.getKeyboardNamesPath(sample.getAbsolutePath(), true)));
                }
                report.put("engineSettings", engineSettings);
                save(pack, report);
                FleksyAPI engine = new FleksyAPI(listener, userWords, sample.getAbsolutePath(),
                    layout, stateDir.getAbsolutePath(), engineSettings.toString());
                engine.setIsTracking(false);
                engine.setIsCollectingData(false);
                engine.setUpdateNoiseEstimation(false);
                JSONObject engineReport = new JSONObject();
                engineReport.put("layout", engine.getCurrentKeyboardLayoutName());
                engineReport.put("loadedVersion", engine.getLoadedLanguagePackVersion());
                engineReport.put("buildTag", engine.getBuildTag());
                JSONObject words = new JSONObject();
                String[] candidates = pack.contains("ru-RU")
                    ? new String[]{"привет", "клавиатура", "молоко", "сегодня", "фыважэщ"}
                    : new String[]{"hello", "keyboard", "milk", "today", "qzxjkqq"};
                for (String word : candidates) words.put(word, engine.knowsWord(word));
                engineReport.put("knownWords", words);
                if (geometry) {
                    engine.setPlatformKeyboardSize(1080, 630);
                    engine.setTextFieldType(0);
                    engine.startTypingSessionWithExtra(true, 4, 1, 1, 0);
                    engine.startOpenKeyboard("");
                    JSONArray pages = new JSONArray();
                    engine.setCapitalizationMode(0);
                    pages.put(page(engine, "letters"));
                    engine.setCapitalizationMode(1);
                    pages.put(page(engine, "shift"));
                    engine.setCapitalizationMode(0);
                    if (tapType(engine, 15, 8)) {
                        pages.put(page(engine, "symbols"));
                        if (tapType(engine, 15, 8)) pages.put(page(engine, "symbols-toggle"));
                        if (tapType(engine, 12)) pages.put(page(engine, "return"));
                    }
                    engineReport.put("geometry", pages);
                    engine.endTypingSession();
                }
                report.put("engine", engineReport);
                report.put("stage", "before_engine_disposal");
                save(pack, report);
                engine.dispose();
                userWords.dispose();
                listener.dispose();
            }
            report.put("stage", "complete");
            save(pack, report);
        } catch (Throwable failure) {
            try {
                report.put("stage", "java_error");
                report.put("error", failure.toString());
                save(pack, report);
            } catch (Exception ignored) { /* The failure remains visible in this process. */ }
        }
        runOnUiThread(() -> output.setText(report.toString()));
    }
}
