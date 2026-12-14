package com.core.xsys4;

import com.core.engine.EngineHostDiagnostic;
import com.core.diagnostics.DiagnosticDetails;
import com.core.diagnostics.DiagnosticTermination;
import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ConfigurationInfo;
import android.os.Bundle;
import android.util.Log;
import android.view.ViewGroup;
import android.widget.Toast;

import org.libsdl.app32.SDLActivity;

import com.core.engine.DoubleBackExit;
import com.core.engine.EnginePlayerOrientation;
import com.core.engine.EngineSurfaceStartupController;
import com.core.engine.EngineUiText;
import com.core.engine.LaunchContract;
import com.core.engine.R;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Locale;

/**
 * System4（xsystem4）宿主 Activity。
 *
 * <p>与 {@code com.core.xsys35.Xs35Activity} 同架构：直接继承 vendored SDL2 2.32.10 Java 层
 * （包名 {@code org.libsdl.app32}，与 System35 共用 {@code libSDL2x.so}），由 SDL 原生主线程执行
 * {@code libxsystem4.so} 的 {@code SDL_main}。宿主负责预检（游戏目录、实际 ini、GLES 3.0、字体）、
 * 拼命令行参数（{@link #getArguments()}，位置参数为 ini 或 AIN 的绝对路径）、承接自定义消息 {@code 0x8000}
 * 打开手册页、返回键与退出进程。
 *
 * <p>xsystem4 的正常退出与致命错误都是 {@code exit()} 整进程，宿主不依赖 {@code onDestroy} 收尾。
 * 进程隔离在 {@code :xsys4}；多开由 {@code singleInstance} 兜底提示。
 */
public class Xs4Activity extends SDLActivity {

    private static final String TAG = "Xs4Activity";

    /** 引擎 {@code SystemService.c} 发出的手册打开命令（自定义消息）。 */
    private static final int COMMAND_OPEN_MANUAL = 0x8000;

    /** OpenGL ES 3.0 的 {@code reqGlEsVersion} 编码值。 */
    private static final int GLES_3_0 = 0x30000;

    /**
     * SDL 线程经 native 回调读取 {@code nativeGetHintBoolean}，库未加载前不可调用；
     * 返回键兜底必须先经本守卫（同 {@code Xs35Activity}）。
     */
    private volatile boolean sdlReady;

    private String gameRoot;
    private File entryFile;
    private int preflightError;
    private EngineSurfaceStartupController startupController;
    private boolean userRequestedExit;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        EngineHostDiagnostic.bind(this);
        String rawGameRoot = firstNonEmpty(
                getIntent().getStringExtra(LaunchContract.PATH),
                getIntent().getStringExtra(LaunchContract.GAME_PATH),
                getIntent().getStringExtra(LaunchContract.PROJECT_ROOT),
                getIntent().getStringExtra(LaunchContract.GAME_DIR));
        if (rawGameRoot == null || !new File(rawGameRoot.trim()).isAbsolute()) {
            preflightError = R.string.engine_xsys4_missing_game_dir;
        } else {
            gameRoot = rawGameRoot.trim();
            entryFile = Xs4Entry.resolve(new File(gameRoot), getIntent().getStringExtra(LaunchContract.XS4_ENTRY));
            if (entryFile == null) {
                preflightError = R.string.engine_xsys4_init_failed;
            } else if (!isAudit() && !supportsGles3()) {
                preflightError = R.string.engine_xsys4_gles3_required;
            }
        }

        // 运行库由启动编排解压；缺失（或 stamp 与当前 APK 不一致）时不能在此 finish：
        // 本类是 SDL 宿主，super.onCreate 才加载运行库，未调用 super 就结束会抛
        // SuperNotCalledException。保持 null 交给 loadLibraries 抛 UnsatisfiedLinkError，
        // 由 SDL 的 mBrokenLibraries 错误路径收场。
        String sdl = com.core.nativeplugin.NativeRuntimePack.libraryPath(
                this, com.core.nativeplugin.NativeRuntimePack.PACK_XSYSTEM, "libSDL2x.so");
        String engine = com.core.nativeplugin.NativeRuntimePack.libraryPath(
                this, com.core.nativeplugin.NativeRuntimePack.PACK_XSYSTEM, "libxsystem4.so");
        if (preflightError == 0 && (sdl == null || engine == null)) {
            Toast.makeText(this, uiString(R.string.engine_xsys4_runtime_pack_missing), Toast.LENGTH_LONG).show();
            Log.w(TAG, "xsystem runtime pack not ready: sdl=" + sdl + " engine=" + engine);
        }
        // 无条件赋值（含 null）：静态字段跨 Activity 实例保留，必须清掉上一次的旧路径。
        sSdlLibraryPath = sdl;
        sEngineLibraryPath = engine;
        EnginePlayerOrientation.lockOnCreate(this, savedInstanceState);
        super.onCreate(savedInstanceState);
        sdlReady = !SDLActivity.mBrokenLibraries;
        if (SDLActivity.mBrokenLibraries) {
            // SDL 已展示运行库加载错误框，不再设置依赖 native 的窗口样式。
            return;
        }

        // Workaround for https://github.com/libsdl-org/SDL/issues/8995 —— 必须 super.onCreate 之后调用，
        // 此时 SDL 单例已建立（sendCommand 依赖 mSingleton）。
        SDLActivity.setWindowStyle(true);

        Log.i(TAG, "xsys4 launch gamedir=" + gameRoot
                + " entry=" + entryFile.getName()
                + " scoped=" + getIntent().getBooleanExtra(LaunchContract.XS4_SCOPED_SAVE_DIR, false)
                + " savedir=" + getIntent().getStringExtra(LaunchContract.XS4_SAVE_DIR)
                + " encoding=" + getIntent().getStringExtra(LaunchContract.XS4_ENCODING));
        if (!isAudit()) attachStartupOverlay();
    }

    private void attachStartupOverlay() {
        if (SDLActivity.mBrokenLibraries || SDLActivity.mSurface == null || SDLActivity.mLayout == null) return;
        ViewGroup content = findViewById(android.R.id.content);
        startupController = new EngineSurfaceStartupController(this);
        startupController.attachTo(content != null ? content : SDLActivity.mLayout,
                SDLActivity.mSurface.getHolder());
    }

    @Override
    protected void onDestroy() {
        // 引擎原生库不可重入，与 Xs35Activity / Artemis / KRKR 宿主同策略：收尾后无条件自杀进程。
        try {
            if (startupController != null) {
                startupController.dispose();
                startupController = null;
            }
            super.onDestroy();
        } finally {
            if (mBrokenLibraries) EngineHostDiagnostic.recordTermination(this, DiagnosticTermination.STARTUP_FAILED);
            else if (userRequestedExit) EngineHostDiagnostic.recordTermination(this, DiagnosticTermination.NORMAL);
            android.os.Process.killProcess(android.os.Process.myPid());
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (startupController != null) startupController.onResume();
    }

    @Override
    protected void onPause() {
        if (startupController != null) startupController.onPause();
        super.onPause();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (startupController != null) startupController.onWindowFocusChanged(hasFocus);
    }

    @Override
    public void onBackPressed() {
        // sdlReady 守卫：native 库未加载时不得调用 nativeGetHintBoolean（同 Xs35Activity）。
        if (!sdlReady || isFinishing() || nativeGetHintBoolean("SDL_ANDROID_TRAP_BACK_BUTTON", false)) {
            return;
        }
        // 游戏内返回键由引擎自绘退出菜单处理（SDL 按键链消费）；本覆写仅覆盖系统直接调用
        // onBackPressed 的路径：单击提示，窗口期内再次返回才真正退出。
        if (DoubleBackExit.shouldExit(this)) {
            userRequestedExit = true;
            superOnBackPressed();
            return;
        }
        Toast.makeText(this, uiString(R.string.engine_xsys4_back_again_to_exit), Toast.LENGTH_SHORT).show();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        EngineHostDiagnostic.recordAdmission(intent, true);
        // singleInstance：游戏运行中再次收到启动请求时不叠加新引擎实例。
        Toast.makeText(this, uiString(R.string.engine_another_game_running), Toast.LENGTH_SHORT).show();
    }

    // ---------- 屏幕方向 ----------

    /**
     * xsystem4 以可缩放窗口创建 SDL 窗口且未设置 SDL_HINT_ORIENTATIONS，上游 SDL 会请求
     * SCREEN_ORIENTATION_FULL_USER，设备锁定竖屏时游戏被信箱化。System4 只支持横屏，故始终锁定
     * 启动时判定的具体横屏方向。
     */
    @Override
    public void setOrientationBis(int w, int h, boolean resizable, String hint) {
        // applyLocked 内部即返回锁定值，不再重复 resolve（P3-14）。
        int orientation = EnginePlayerOrientation.applyLocked(this);
        Log.v(TAG, "force locked landscape=" + orientation + " (w=" + w + ", h=" + h + ", resizable=" + resizable + ", hint=" + hint + ")");
    }

    @Override
    public void setRequestedOrientation(int requestedOrientation) {
        EnginePlayerOrientation.applyWithSuper(this, super::setRequestedOrientation);
    }

    // ---------- SDL 主循环参数 ----------

    // 引擎库从运行库包按绝对路径加载；libSDL2x.so 同包，先加载依赖。
    private static volatile String sSdlLibraryPath;
    private static volatile String sEngineLibraryPath;

    @Override
    protected EngineHostDiagnostic startupFailureCode() {
        if (preflightError == R.string.engine_xsys4_missing_game_dir) return EngineHostDiagnostic.ENGINE_GAME_DIRECTORY_INVALID;
        if (preflightError == R.string.engine_xsys4_init_failed) return EngineHostDiagnostic.ENGINE_ENTRY_MISSING;
        if (preflightError == R.string.engine_xsys4_gles3_required) return EngineHostDiagnostic.ENGINE_DEVICE_REQUIREMENT_UNMET;
        return super.startupFailureCode();
    }

    @Override
    public void loadLibraries() {
        if (preflightError != 0) throw new UnsatisfiedLinkError(uiString(preflightError));
        String sdl = sSdlLibraryPath;
        String engine = sEngineLibraryPath;
        if (sdl == null || engine == null) throw new UnsatisfiedLinkError("xsystem runtime pack missing");
        System.load(sdl);
        System.load(engine);
    }

    @Override
    protected String getMainSharedObject() {
        String path = sEngineLibraryPath;
        // SDL 默认返回 nativeLibraryDir + 库名，这里换成运行库包解压后的绝对路径。
        return path != null ? path : super.getMainSharedObject();
    }

    @Override
    protected String[] getLibraries() {
        // 实际加载顺序由覆写的 loadLibraries() 决定（SDL2x → xsystem4），主库路径由
        // getMainSharedObject() 返回解压后的绝对路径；SDL2x 与 System35 共用，其余依赖均静态链入。
        return new String[] { "SDL2x" };
    }

    @Override
    protected String[] getArguments() {
        // 选项全部置于位置参数（游戏 ini）之前；位置参数必须最后。
        ArrayList<String> args = new ArrayList<>();

        // 存档目录必须由 App 下发且为绝对路径：缺省时引擎按 home 推导，Android 下 home 不可用。
        String saveDir = getIntent().getStringExtra(LaunchContract.XS4_SAVE_DIR);
        if (saveDir != null && !saveDir.trim().isEmpty()) {
            if (new File(saveDir.trim()).isAbsolute()) {
                args.add("--save-folder");
                args.add(saveDir.trim());
            } else {
                Log.w(TAG, "xsys4 ignore non-absolute save dir: " + saveDir);
            }
        }
        Intent intent = getIntent();
        String format = intent.getStringExtra(LaunchContract.XS4_SAVE_FORMAT);
        if ("rsm".equals(format) || "json".equals(format)) args.add("--save-format=" + format);
        addOption(args, "--encoding", Xs4Fonts.explicitEncoding(intent.getStringExtra(LaunchContract.XS4_ENCODING)));
        addOption(args, "--font-gothic", Xs4Fonts.argument(intent.getStringExtra(LaunchContract.XS4_FONT_GOTHIC_PATH),
                intent.getIntExtra(LaunchContract.XS4_GOTHIC_INDEX, -1)));
        addOption(args, "--font-mincho", Xs4Fonts.argument(intent.getStringExtra(LaunchContract.XS4_FONT_MINCHO_PATH),
                intent.getIntExtra(LaunchContract.XS4_MINCHO_INDEX, -1)));
        addOption(args, "--font-fnl", Xs4Fonts.fnlArgument(intent.getStringExtra(LaunchContract.XS4_FNL_PATH)));

        float scale = intent.getFloatExtra(LaunchContract.XS4_FONT_SCALE, Float.NaN);
        if (Float.isFinite(scale) && Math.abs(scale) >= 0.01f) {
            addOption(args, "--font-x-scale", Float.toString(scale));
        }
        if (intent.hasExtra(LaunchContract.XS4_PROPORTIONAL)) {
            args.add(intent.getBooleanExtra(LaunchContract.XS4_PROPORTIONAL, false)
                    ? "--font-proportional" : "--no-font-proportional");
        }
        if (intent.getBooleanExtra(LaunchContract.XS4_ECHO_MESSAGE, false)) args.add("--echo-message");
        if (isAudit()) {
            nativeSetenv("TYRANOR_XS4_AUDIT_TITLE", uiString(R.string.engine_xsys4_audit_title));
            nativeSetenv("TYRANOR_XS4_AUDIT_EMPTY", uiString(R.string.engine_xsys4_audit_empty));
            nativeSetenv("TYRANOR_XS4_AUDIT_TRUNCATED", uiString(R.string.engine_xsys4_audit_truncated));
            args.add("--audit");
        }

        // 手柄：仅 on/off 下发，auto 交引擎默认。
        String joypad = getIntent().getStringExtra(LaunchContract.XS4_JOYPAD);
        if (joypad != null) {
            String value = joypad.trim().toLowerCase(Locale.ROOT);
            if ("on".equals(value) || "off".equals(value)) {
                args.add("--joypad=" + value);
            }
        }

        int msgSkipDelay = intent.getIntExtra(LaunchContract.XS4_MSGSKIP_DELAY, -1);
        if (msgSkipDelay >= 0) {
            args.add("--msgskip-delay");
            args.add(String.valueOf(msgSkipDelay));
        }

        args.add("--");
        args.add(entryFile.getAbsolutePath());
        return args.toArray(new String[0]);
    }

    protected boolean isAudit() {
        return false;
    }

    private static void addOption(ArrayList<String> args, String option, String value) {
        if (value == null) return;
        args.add(option);
        args.add(value);
    }

    // ---------- 自定义消息（手册） ----------

    /**
     * 引擎发出 {@link #COMMAND_OPEN_MANUAL} 时打开游戏手册。手册缺失时静默不响应（不崩溃、不提示）；
     * 命令本身已被消费，返回 true。
     */
    @Override
    protected boolean onUnhandledMessage(int command, Object param) {
        if (command != COMMAND_OPEN_MANUAL) {
            return super.onUnhandledMessage(command, param);
        }
        openManual();
        return true;
    }

    private void openManual() {
        File manualDir = findChildIgnoreCase(new File(gameRoot), "Manual", true);
        File index = manualDir == null ? null : findChildIgnoreCase(manualDir, "index.html", false);
        if (index == null) {
            Log.i(TAG, "xsys4 manual not found under " + gameRoot);
            return;
        }
        try {
            File root = manualDir.getCanonicalFile();
            File page = index.getCanonicalFile();
            if (!Xs4ManualActivity.isInsideManualDir(root, page)) {
                Log.w(TAG, "xsys4 manual index escapes Manual/, ignored: " + page.getPath());
                return;
            }
            // 手册与宿主同 taskAffinity（com.core.Xsys4）：NEW_TASK 使其落入宿主任务，返回键回到游戏而非游戏库。
            // 需真机验证返回键行为。
            Intent intent = new Intent(this, Xs4ManualActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            EnginePlayerOrientation.forwardToIntent(this, intent);
            Intent player = getIntent();
            LaunchContract.forwardDiagnostics(player, intent);
            intent.putExtra(LaunchContract.ROOT_URI, player.getStringExtra(LaunchContract.ROOT_URI));
            intent.putExtra(LaunchContract.UI_LANGUAGE_TAG, player.getStringExtra(LaunchContract.UI_LANGUAGE_TAG));
            intent.putExtra(LaunchContract.DARK_MODE, player.getBooleanExtra(LaunchContract.DARK_MODE, false));
            for (String key : new String[] { LaunchContract.THEME_COLOR_CARD, LaunchContract.THEME_COLOR_TEXT }) {
                if (player.hasExtra(key)) intent.putExtra(key, player.getIntExtra(key, 0));
            }
            intent.putExtra(Xs4ManualActivity.EXTRA_GAME_ROOT, new File(gameRoot).getCanonicalPath());
            intent.putExtra(Xs4ManualActivity.EXTRA_MANUAL_DIR, root.getPath());
            intent.putExtra(Xs4ManualActivity.EXTRA_INDEX_PATH, page.getPath());
            startActivity(intent);
        } catch (IOException e) {
            EngineHostDiagnostic.ENGINE_MANUAL_UNAVAILABLE.record(this, DiagnosticDetails.fromException(e));
            Log.w(TAG, "xsys4 manual path resolution failed", e);
        }
    }

    // ---------- 预检工具 ----------

    /** 目录内大小写不敏感地查找指定名称的子目录（{@code directory=true}）或普通文件。 */
    static File findChildIgnoreCase(File dir, String name, boolean directory) {
        File[] children = dir.listFiles();
        if (children == null) {
            return null;
        }
        for (File child : children) {
            if (child.getName().equalsIgnoreCase(name)
                    && (directory ? child.isDirectory() : child.isFile())) {
                return child;
            }
        }
        return null;
    }

    private boolean supportsGles3() {
        ActivityManager am = (ActivityManager) getSystemService(Context.ACTIVITY_SERVICE);
        ConfigurationInfo info = am != null ? am.getDeviceConfigurationInfo() : null;
        // reqGlEsVersion<=0 表示系统未报告版本（并非只支持 GLES 1），放行；与 App 侧 Xs4Preflight.hasGles3 同口径。
        return info == null || info.reqGlEsVersion <= 0 || info.reqGlEsVersion >= GLES_3_0;
    }

    private String uiString(int resourceId) {
        return EngineUiText.get(this, resourceId);
    }

    private static String firstNonEmpty(String... values) {
        for (String value : values) {
            if (value != null && !value.trim().isEmpty()) {
                return value;
            }
        }
        return null;
    }
}
