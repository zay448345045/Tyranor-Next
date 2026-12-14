package com.core.xsys4;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.res.TypedArray;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.util.Log;
import android.view.ViewGroup;
import android.webkit.MimeTypeMap;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import com.core.diagnostics.DiagnosticDetails;
import com.core.engine.EngineHostDiagnostic;
import android.webkit.WebViewClient;
import android.widget.LinearLayout;

import androidx.appcompat.widget.Toolbar;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;

import com.core.engine.EnginePlayerOrientation;
import com.core.engine.EngineThemeColors;
import com.core.engine.EngineUiText;
import com.core.engine.LaunchContract;
import com.core.engine.R;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.Collections;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * System4 游戏手册页：WebView 只读展示游戏 {@code Manual/index.html}（引擎自定义消息 0x8000 触发）。
 *
 * <p>本地页面与资源由虚拟 HTTPS 域读取。入口在 Manual/ 内，链接和资源可访问同一游戏目录。
 * WebView 禁用 JavaScript 和 file/content 访问。仅用户点按的 HTTP(S) 外链交给系统处理。
 */
public final class Xs4ManualActivity extends Activity {

    private static final String TAG = "Xs4ManualActivity";

    /** WebView 数据目录后缀：与主进程及其它引擎进程隔离（API 28+ 多进程共用默认目录会抛异常）。 */
    private static final String WEBVIEW_DATA_SUFFIX = "xsys4";
    private static final String MANUAL_HOST = "appassets.androidplatform.net";
    private static final String MANUAL_ORIGIN = "https://" + MANUAL_HOST;
    private static final Map<String, String> MANUAL_HEADERS;

    static {
        Map<String, String> headers = new HashMap<>();
        headers.put("Cache-Control", "no-store");
        headers.put("Content-Security-Policy", "default-src 'self' data:; script-src 'none'; "
                + "style-src 'self' 'unsafe-inline'; object-src 'none'; form-action 'none'; "
                + "connect-src 'none'; base-uri 'self'");
        MANUAL_HEADERS = Collections.unmodifiableMap(headers);
    }

    static final String EXTRA_GAME_ROOT = "xs4_manual_game_root";
    static final String EXTRA_MANUAL_DIR = "xs4_manual_dir";
    static final String EXTRA_INDEX_PATH = "xs4_manual_index";

    private WebView webView;

    @Override
    public void setRequestedOrientation(int requestedOrientation) {
        EnginePlayerOrientation.applyWithSuper(this, super::setRequestedOrientation);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        EnginePlayerOrientation.lockOnCreate(this, savedInstanceState);
        super.onCreate(savedInstanceState);
        File gameDir = absoluteFileExtra(EXTRA_GAME_ROOT);
        File manualDir = absoluteFileExtra(EXTRA_MANUAL_DIR);
        File index = absoluteFileExtra(EXTRA_INDEX_PATH);
        if (!isValidEntry(gameDir, manualDir, index)) {
            EngineHostDiagnostic.ENGINE_MANUAL_UNAVAILABLE.record(this);
            finish();
            return;
        }

        // 必须在本进程任何 WebView 实例创建之前调用（同 RpgMakerActivity）。
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try {
                WebView.setDataDirectorySuffix(WEBVIEW_DATA_SUFFIX);
            } catch (RuntimeException e) {
                Log.w(TAG, "webview data suffix not applied", e);
            }
        }

        webView = new WebView(this);
        Toolbar toolbar = createToolbar();
        CharSequence defaultTitle = toolbar.getTitle();
        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onReceivedTitle(WebView view, String title) {
                toolbar.setTitle(title == null || title.trim().isEmpty() || title.equals(view.getUrl())
                        ? defaultTitle : title);
            }
        });
        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(false);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        webView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                if (!"GET".equals(request.getMethod())) return true;
                Uri url = request.getUrl();
                if (isManualOrigin(parseUri(url.toString()))) return false;
                if (request.isForMainFrame() && request.hasGesture() && !request.isRedirect()
                        && isExternalWebLink(url.toString())) {
                    try {
                        startActivity(new Intent(Intent.ACTION_VIEW, url)
                                .addCategory(Intent.CATEGORY_BROWSABLE));
                    } catch (ActivityNotFoundException | SecurityException e) {
                        Log.w(TAG, "No handler for the manual's external link", e);
                    }
                }
                return true;
            }

            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                if ("GET".equals(request.getMethod())) {
                    File file = resolveManualResource(gameDir, request.getUrl().toString());
                    if (file != null) {
                        try {
                            return new WebResourceResponse(manualMimeType(file), null, 200, "OK",
                                    MANUAL_HEADERS, new FileInputStream(file));
                        } catch (IOException | SecurityException e) {
                            EngineHostDiagnostic.ENGINE_MANUAL_UNAVAILABLE.record(Xs4ManualActivity.this, DiagnosticDetails.fromException(e));
                            Log.w(TAG, "Manual resource could not be opened", e);
                        }
                    }
                }
                return new WebResourceResponse("text/plain", "UTF-8", 404, "Not Found",
                        MANUAL_HEADERS, new ByteArrayInputStream(new byte[0]));
            }
        });
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setBackgroundColor(EngineThemeColors.fromIntent(getIntent()).getCard());
        int toolbarHeight = Math.round(64 * getResources().getDisplayMetrics().density);
        content.addView(toolbar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, toolbarHeight));
        content.addView(webView, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        setContentView(content);
        configureSystemBars(content);

        String entryPath = gameDir.toPath().relativize(index.toPath()).toString();
        webView.loadUrl(Uri.parse(MANUAL_ORIGIN).buildUpon().path("/" + entryPath).build().toString());
    }

    private Toolbar createToolbar() {
        EngineThemeColors.Palette colors = EngineThemeColors.fromIntent(getIntent());
        Toolbar toolbar = new Toolbar(this);
        toolbar.setTitle(EngineUiText.get(this, R.string.engine_xsys4_manual_title));
        toolbar.setTitleTextColor(colors.getText());
        TypedArray icons = obtainStyledAttributes(new int[] { androidx.appcompat.R.attr.homeAsUpIndicator });
        Drawable back;
        try {
            back = icons.getDrawable(0);
        } finally {
            icons.recycle();
        }
        if (back == null) {
            back = androidx.appcompat.content.res.AppCompatResources.getDrawable(
                    this, androidx.appcompat.R.drawable.abc_ic_ab_back_material);
        }
        if (back != null) {
            back = back.mutate();
            back.setTint(colors.getText());
            toolbar.setNavigationIcon(back);
        }
        toolbar.setNavigationContentDescription(EngineUiText.get(this, R.string.engine_xsys4_manual_back));
        toolbar.setNavigationOnClickListener(view -> onBackPressed());
        return toolbar;
    }

    private void configureSystemBars(LinearLayout content) {
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        getWindow().setStatusBarColor(Color.TRANSPARENT);
        getWindow().setNavigationBarColor(Color.TRANSPARENT);
        boolean lightBars = !getIntent().getBooleanExtra(LaunchContract.DARK_MODE, false);
        WindowInsetsControllerCompat controller = WindowCompat.getInsetsController(getWindow(), content);
        controller.setAppearanceLightStatusBars(lightBars);
        controller.setAppearanceLightNavigationBars(lightBars);
        ViewCompat.setOnApplyWindowInsetsListener(content, (view, insets) -> {
            Insets safe = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            view.setPadding(safe.left, safe.top, safe.right, safe.bottom);
            return WindowInsetsCompat.CONSUMED;
        });
        ViewCompat.requestApplyInsets(content);
    }

    @Override
    protected void onResume() {
        super.onResume();
        EnginePlayerOrientation.applyLocked(this);
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        EnginePlayerOrientation.saveState(this, outState);
        super.onSaveInstanceState(outState);
    }

    @Override
    public void onBackPressed() {
        finish();
    }

    @Override
    protected void onDestroy() {
        if (webView != null) {
            ViewGroup parent = (ViewGroup) webView.getParent();
            if (parent != null) {
                parent.removeView(webView);
            }
            webView.stopLoading();
            webView.destroy();
            webView = null;
        }
        super.onDestroy();
    }

    /** 将虚拟域路径映射到游戏根目录内的普通文件。 */
    static File resolveManualResource(File gameDir, String url) {
        URI uri = parseUri(url);
        if (gameDir == null || !isManualOrigin(uri)) return null;
        String path = uri.getPath();
        if (path == null || !path.startsWith("/")) return null;
        try {
            File file = new File(gameDir, path.substring(1)).getCanonicalFile();
            return isInsideManualDir(gameDir, file) && file.isFile() ? file : null;
        } catch (IOException | SecurityException e) {
            return null;
        }
    }

    static boolean isExternalWebLink(String url) {
        URI uri = parseUri(url);
        return uri != null && uri.getHost() != null && !MANUAL_HOST.equalsIgnoreCase(uri.getHost())
                && uri.getRawUserInfo() == null && uri.getPort() <= 65535
                && ("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()));
    }

    private static boolean isManualOrigin(URI uri) {
        return uri != null && "https".equalsIgnoreCase(uri.getScheme())
                && MANUAL_HOST.equalsIgnoreCase(uri.getHost()) && uri.getPort() == -1
                && uri.getRawUserInfo() == null;
    }

    private static URI parseUri(String url) {
        if (url == null) return null;
        try {
            return new URI(url);
        } catch (URISyntaxException e) {
            return null;
        }
    }

    private static String manualMimeType(File file) {
        String name = file.getName();
        int dot = name.lastIndexOf('.');
        String extension = dot == -1 ? "" : name.substring(dot + 1).toLowerCase(Locale.ROOT);
        String mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension);
        return mime == null ? "application/octet-stream" : mime;
    }

    /**
     * 两者取规范路径（解析 {@code ..} 与符号链接）后，target 必须严格位于 manualDir 之下。
     * 前缀判定带路径分隔符，避免 {@code ManualX} 冒充 {@code Manual}；manualDir 本身不算「之下」。
     */
    static boolean isInsideManualDir(File manualDir, File target) throws IOException {
        return target.getCanonicalPath().startsWith(manualDir.getCanonicalPath() + File.separator);
    }

    static boolean isValidEntry(File gameDir, File manualDir, File index) {
        if (gameDir == null || manualDir == null || index == null || !index.isFile()) {
            return false;
        }
        try {
            return isInsideManualDir(gameDir, manualDir) && isInsideManualDir(manualDir, index);
        } catch (IOException | SecurityException e) {
            return false;
        }
    }

    private File absoluteFileExtra(String key) {
        String value = getIntent().getStringExtra(key);
        if (value == null || value.trim().isEmpty()) {
            return null;
        }
        File file = new File(value);
        if (!file.isAbsolute()) return null;
        try {
            return file.getCanonicalFile();
        } catch (IOException | SecurityException e) {
            return null;
        }
    }
}
