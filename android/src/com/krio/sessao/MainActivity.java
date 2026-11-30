package com.krio.sessao;

import android.app.Activity;
import android.content.Intent;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.KeyEvent;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.WindowManager;
import android.webkit.ConsoleMessage;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/* App do Sessão na TV: a interface é uma página (WebView) e o vídeo toca no ExoPlayer, numa superfície por baixo dela. */
public class MainActivity extends Activity implements SurfaceHolder.Callback, Engine.Host {
    private Handler ui;
    private AudioManager audio;
    private FrameLayout root;
    private SurfaceView surface;
    private SurfaceHolder holder;
    private WebView web;
    private Engine eng;
    private boolean surfaceReady = false, ticking = false;
    private int videoW = 0, videoH = 0;
    private long lastBack = 0;
    private boolean externalOpen = false;

    private final Runnable tick = new Runnable() {
        public void run() {
            if (eng != null) eng.tick();
            if (ticking) ui.postDelayed(this, 250);
        }
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        ui = new Handler(Looper.getMainLooper());
        audio = (AudioManager) getSystemService(AUDIO_SERVICE);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);

        root = new FrameLayout(this);
        root.setBackgroundColor(0xff000000);
        surface = new SurfaceView(this);
        surface.getHolder().addCallback(this);
        root.addView(surface, new FrameLayout.LayoutParams(-1, -1, android.view.Gravity.CENTER));
        web = new WebView(this);
        web.setBackgroundColor(0x00000000);
        root.addView(web, new FrameLayout.LayoutParams(-1, -1));
        setContentView(root);
        maxRefreshRate();

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setAllowFileAccess(true);
        s.setAllowFileAccessFromFileURLs(true);
        s.setAllowUniversalAccessFromFileURLs(true);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(true);
        s.setUserAgentString(s.getUserAgentString() + " SessaoTV/1.0");
        s.setTextZoom(100);
        prefs = getSharedPreferences("sessao", MODE_PRIVATE);
        web.setWebViewClient(new WebViewClient() {
            @Override public void onPageStarted(WebView v, String url, android.graphics.Bitmap icon) {
                bootDone = false;
                loadedBuild = buildOf(readFile(uiFile()));
                ui.removeCallbacks(bootWatch);
                ui.postDelayed(bootWatch, BOOT_TIMEOUT);
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override public boolean onConsoleMessage(ConsoleMessage m) {
                Log.i("SessaoJS", m.message());
                dbg(m.message());
                return true;
            }
        });
        web.addJavascriptInterface(new Bridge(), "SessaoNative");
        web.setFocusable(true);
        web.setFocusableInTouchMode(true);
        web.requestFocus();
        web.loadUrl("file://" + prepareUi().getAbsolutePath());
        checkUpdate();
    }

    /* ---------- atualização da interface pelo GitHub ---------- */
    static final String UPDATE_API = "https://api.github.com/repos/linniker-n/sessao-tv/contents/index.html";
    static final String UPDATE_RAW = "https://raw.githubusercontent.com/linniker-n/sessao-tv/main/index.html";
    private volatile boolean updatePending = false;
    private long lastCheck = 0;

    private static int buildOf(byte[] d) {
        if (d == null) return -1;
        String head = new String(d, 0, Math.min(d.length, 4000));
        Matcher m = Pattern.compile("name=\"sessao-build\" content=\"(\\d+)\"").matcher(head);
        return m.find() ? Integer.parseInt(m.group(1)) : 0;
    }
    private static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        byte[] buf = new byte[16384]; int n;
        while ((n = in.read(buf)) > 0) o.write(buf, 0, n);
        in.close();
        return o.toByteArray();
    }
    private static byte[] readFile(File f) { try { return readAll(new FileInputStream(f)); } catch (Exception e) { return null; } }
    private static boolean writeFile(File f, byte[] d) {
        try {
            File tmp = new File(f.getAbsolutePath() + ".tmp");
            FileOutputStream o = new FileOutputStream(tmp); o.write(d); o.close();
            return tmp.renameTo(f);
        } catch (Exception e) { return false; }
    }
    /* usa a versão mais nova entre a que veio no app e a baixada */
    private File prepareUi() {
        File f = new File(getFilesDir(), "index.html");
        try {
            byte[] bundled = readAll(getAssets().open("index.html"));
            byte[] cur = f.exists() ? readFile(f) : null;
            if (cur == null || buildOf(bundled) > buildOf(cur)) writeFile(f, bundled);
        } catch (Exception e) { }
        return f;
    }
    private byte[] download(String u, boolean api) {
        try {
            HttpURLConnection c = (HttpURLConnection) new URL(u + (u.indexOf('?') < 0 ? "?" : "&") + "t=" + System.currentTimeMillis()).openConnection();
            c.setConnectTimeout(10000); c.setReadTimeout(20000);
            c.setRequestProperty("User-Agent", "SessaoTV");
            c.setRequestProperty("Cache-Control", "no-cache");
            if (api) c.setRequestProperty("Accept", "application/vnd.github.raw");
            if (c.getResponseCode() != 200) return null;
            return readAll(c.getInputStream());
        } catch (Exception e) { return null; }
    }
    private void checkUpdate() {
        long now = System.currentTimeMillis();
        if (now - lastCheck < 10 * 60 * 1000L) return;
        lastCheck = now;
        new Thread(new Runnable() { public void run() {
            byte[] d = download(UPDATE_API, true);
            if (d == null || buildOf(d) <= 0) d = download(UPDATE_RAW, false);
            if (d == null || d.length < 20000) return;
            String t = new String(d, 0, Math.min(d.length, 4000));
            if (t.indexOf("<title>Sess") < 0) return;
            File f = new File(getFilesDir(), "index.html");
            if (buildOf(d) <= buildOf(readFile(f))) return;
            if (prefs != null && buildOf(d) == prefs.getInt("badBuild", -1)) return; /* essa já deu erro aqui */
            if (!writeFile(f, d)) return;
            updatePending = true;
            ui.post(new Runnable() { public void run() { offerReload(); } });
        } }).start();
    }
    private void offerReload() {
        if (!updatePending) return;
        web.evaluateJavascript("(window.__updateReady?window.__updateReady():false)", new ValueCallback<String>() {
            public void onReceiveValue(String v) { if ("true".equals(v)) updatePending = false; }
        });
    }

    /* ---------- proteção contra atualização com defeito ----------
       Toda vez que a interface carrega, ela tem BOOT_TIMEOUT para avisar (SessaoNative.bootOk) que abriu direito.
       Se não avisar (erro de JavaScript, página em branco...), o app volta para a última versão que funcionou
       (ou para a que veio dentro do APK) e não baixa mais aquela versão com defeito. */
    static final long BOOT_TIMEOUT = 45000;
    private android.content.SharedPreferences prefs;
    private volatile boolean bootDone = false;
    private int loadedBuild = 0, rollbacks = 0;
    private String rollbackMsg = null;
    private final Runnable bootWatch = new Runnable() { public void run() { if (!bootDone) rollback(); } };

    private File uiFile() { return new File(getFilesDir(), "index.html"); }
    private File goodFile() { return new File(getFilesDir(), "index.good.html"); }
    private byte[] bundledUi() { try { return readAll(getAssets().open("index.html")); } catch (Exception e) { return null; } }

    private void rollback() {
        int bad = loadedBuild;
        if (rollbacks >= 2) { dbg("interface " + bad + " não abriu e não há outra versão para tentar"); return; }
        rollbacks++;
        prefs.edit().putInt("badBuild", bad).apply();
        byte[] good = readFile(goodFile()), bundled = bundledUi(), pick = null;
        if (good != null && buildOf(good) > 0 && buildOf(good) != bad) pick = good;
        else if (bundled != null && buildOf(bundled) != bad) pick = bundled;
        if (pick == null || !writeFile(uiFile(), pick)) { dbg("interface " + bad + " não abriu e não consegui voltar"); return; }
        rollbackMsg = "A versão " + bad + " da interface deu erro ao abrir. Voltei para a versão " + buildOf(pick) + ".";
        dbg("rollback: " + rollbackMsg);
        web.loadUrl("file://" + uiFile().getAbsolutePath());
    }
    /* a interface avisou que abriu: vira a "última versão boa" */
    private void bootOk(int build) {
        bootDone = true;
        ui.removeCallbacks(bootWatch);
        File f = uiFile();
        byte[] cur = readFile(f);
        if (cur != null && buildOf(cur) == build && build > buildOf(readFile(goodFile()))) writeFile(goodFile(), cur);
        if (rollbackMsg != null) {
            js("window.toast&&toast(" + org.json.JSONObject.quote(rollbackMsg) + ",8000)");
            rollbackMsg = null;
        }
    }

    /* ---------- pede a maior taxa de atualização que a TV aceita na mesma resolução ---------- */
    private void maxRefreshRate() {
        try {
            if (android.os.Build.VERSION.SDK_INT < 23) return;
            android.view.Display d = getWindowManager().getDefaultDisplay();
            android.view.Display.Mode cur = d.getMode(), best = cur;
            android.view.Display.Mode[] ms = d.getSupportedModes();
            for (int i = 0; ms != null && i < ms.length; i++) {
                android.view.Display.Mode m = ms[i];
                if (m.getPhysicalWidth() == cur.getPhysicalWidth() && m.getPhysicalHeight() == cur.getPhysicalHeight()
                        && m.getRefreshRate() > best.getRefreshRate() + 0.5f) best = m;
            }
            WindowManager.LayoutParams lp = getWindow().getAttributes();
            lp.preferredDisplayModeId = best.getModeId();
            lp.preferredRefreshRate = best.getRefreshRate();
            getWindow().setAttributes(lp);
        } catch (Throwable t) { }
    }

    /* ---------- controle remoto: o Voltar passa pela interface ---------- */
    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        int k = e.getKeyCode();
        if (k == KeyEvent.KEYCODE_BACK || k == KeyEvent.KEYCODE_ESCAPE) {
            if (e.getAction() == KeyEvent.ACTION_UP) handleBack();
            return true;
        }
        return super.dispatchKeyEvent(e);
    }
    private void handleBack() {
        web.evaluateJavascript("(window.__onBack?window.__onBack():false)", new ValueCallback<String>() {
            public void onReceiveValue(String v) {
                if ("true".equals(v)) return;
                long now = System.currentTimeMillis();
                if (now - lastBack < 2500) { finish(); return; }
                lastBack = now;
                js("window.toast&&toast('Aperte voltar de novo para sair')");
            }
        });
    }
    private void js(final String code) {
        ui.post(new Runnable() { public void run() { web.evaluateJavascript(code, null); } });
    }

    /* ---------- superfície do vídeo ---------- */
    public void surfaceCreated(SurfaceHolder h) { holder = h; surfaceReady = true; }
    public void surfaceChanged(SurfaceHolder h, int f, int w, int hh) { fitVideo(); }
    public void surfaceDestroyed(SurfaceHolder h) { surfaceReady = false; }
    private void fitVideo() {
        if (videoW <= 0 || videoH <= 0) return;
        int W = root.getWidth(), H = root.getHeight();
        if (W <= 0 || H <= 0) return;
        int w = W, h = (int) ((long) W * videoH / videoW);
        if (h > H) { h = H; w = (int) ((long) H * videoW / videoH); }
        surface.setLayoutParams(new FrameLayout.LayoutParams(w, h, android.view.Gravity.CENTER));
    }
    public void onVideoSize(int w, int h) { videoW = w; videoH = h; fitVideo(); }
    public void log(String s) { dbg(s); }
    public void onCues(final String text) {
        String t = text == null ? "" : text.replace("\\", "\\\\").replace("'", "\\'").replace("\n", "\\n").replace("\r", "");
        js("window.__nativeCue&&__nativeCue('" + t + "')");
    }

    private void startPlayer(String url, long startMs) {
        if (eng == null) eng = new Engine(this, surface, this);
        videoW = 0; videoH = 0;
        surface.setLayoutParams(new FrameLayout.LayoutParams(-1, -1, android.view.Gravity.CENTER));
        eng.start(url, startMs);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        ticking = true;
        ui.removeCallbacks(tick);
        ui.postDelayed(tick, 250);
    }
    private void releasePlayer() {
        ticking = false;
        ui.removeCallbacks(tick);
        if (eng != null) eng.stop();
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }
    private String runOnUiAndWait(final Callable<String> c) {
        final String[] out = {"[]"};
        final CountDownLatch latch = new CountDownLatch(1);
        ui.post(new Runnable() { public void run() { try { out[0] = c.call(); } catch (Exception e) { } latch.countDown(); } });
        try { latch.await(2, TimeUnit.SECONDS); } catch (InterruptedException e) { }
        return out[0];
    }

    /* registro para depuração: /sdcard/Android/data/com.krio.sessao/files/debug.txt */
    void dbg(String s) {
        try {
            File d = getExternalFilesDir(null); if (d == null) return;
            File f = new File(d, "debug.txt"); if (f.length() > 300000) f.delete();
            FileOutputStream o = new FileOutputStream(f, true);
            o.write((new java.text.SimpleDateFormat("HH:mm:ss.SSS").format(new java.util.Date()) + " " + s + "\n").getBytes("UTF-8")); o.close();
        } catch (Exception e) { }
    }

    /* ---------- ponte com a interface (window.SessaoNative) ---------- */
    public class Bridge {
        @JavascriptInterface
        public void play(final String url, final long start) {
            ui.post(new Runnable() { public void run() { startPlayer(url, start); } });
        }
        @JavascriptInterface
        public void pause() { ui.post(new Runnable() { public void run() { if (eng != null) eng.pause(); } }); }
        @JavascriptInterface
        public void resume() { ui.post(new Runnable() { public void run() { if (eng != null) eng.resume(); } }); }
        @JavascriptInterface
        public void seek(final long ms) { ui.post(new Runnable() { public void run() { if (eng != null) eng.seek(ms); } }); }
        @JavascriptInterface
        public void stop() { ui.post(new Runnable() { public void run() { releasePlayer(); } }); }
        @JavascriptInterface
        public String state() {
            Engine e = eng;
            if (e == null) return "{\"pos\":0,\"dur\":0,\"playing\":false,\"buffering\":true,\"ended\":false,\"error\":0}";
            return "{\"pos\":" + e.pos + ",\"dur\":" + e.dur + ",\"playing\":" + e.playing + ",\"buffering\":" + e.buffering
                    + ",\"ended\":" + e.ended + ",\"error\":" + e.error + ",\"prepared\":" + e.prepared + "}";
        }
        @JavascriptInterface
        public String audioTracks() {
            return runOnUiAndWait(new Callable<String>() { public String call() { return eng == null ? "[]" : eng.audioJson(); } });
        }
        @JavascriptInterface
        public String textTracks() {
            return runOnUiAndWait(new Callable<String>() { public String call() { return eng == null ? "[]" : eng.textJson(); } });
        }
        @JavascriptInterface
        public void selectText(final int i) {
            ui.post(new Runnable() { public void run() { if (eng != null) eng.selectText(i); } });
        }
        @JavascriptInterface
        public void selectAudio(final int i) {
            ui.post(new Runnable() { public void run() { if (eng != null) eng.selectAudio(i); } });
        }
        @JavascriptInterface
        public double getVolume() {
            try { int max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC); return max > 0 ? (double) audio.getStreamVolume(AudioManager.STREAM_MUSIC) / max : 1; }
            catch (Exception e) { return 1; }
        }
        @JavascriptInterface
        public void setVolume(final double v) {
            ui.post(new Runnable() { public void run() {
                try { int max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC); audio.setStreamVolume(AudioManager.STREAM_MUSIC, (int) Math.round(Math.max(0, Math.min(1, v)) * max), AudioManager.FLAG_SHOW_UI); }
                catch (Exception e) { }
            } });
        }
        /* abre o vídeo em outro player instalado (VLC, MX...) */
        @JavascriptInterface
        public void openExternal(final String url, final String title, final long posMs) {
            ui.post(new Runnable() { public void run() {
                try {
                    if (eng != null) eng.pause();
                    Intent i = new Intent(Intent.ACTION_VIEW);
                    i.setDataAndType(Uri.parse(url), "video/*");
                    i.putExtra("title", title);
                    i.putExtra("position", (int) posMs);
                    i.putExtra("from_start", false);
                    externalOpen = true;
                    startActivity(Intent.createChooser(i, "Abrir com"));
                } catch (Exception e) {
                    externalOpen = false;
                    js("window.toast&&toast('Nenhum outro player instalado. Instale o VLC pela loja da TV.')");
                }
            } });
        }
        @JavascriptInterface
        public void sound(int k) { try { audio.playSoundEffect(k); } catch (Exception e) { } }
        @JavascriptInterface
        public int nativeVersion() { return 5; }
        @JavascriptInterface
        public void bootOk(final int build) { ui.post(new Runnable() { public void run() { MainActivity.this.bootOk(build); } }); }
        /* confere as faixas de áudio de uma fonte sem tocar (resposta em window.__probe(id, json)) */
        @JavascriptInterface
        public void probeAudio(final String id, final String url) {
            new Thread(new Runnable() { public void run() {
                String res = Probe.audio(MainActivity.this, url);
                dbg("probe " + id + " " + res);
                final String js = "window.__probe&&window.__probe(" + org.json.JSONObject.quote(id) + "," + res + ")";
                ui.post(new Runnable() { public void run() { if (web != null) web.evaluateJavascript(js, null); } });
            } }).start();
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        ui.removeCallbacks(bootWatch); /* em segundo plano a página fica parada: não conta como erro */
        if (eng != null && !externalOpen) eng.pause();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (web != null) web.onResume();
        if (!bootDone && prefs != null) { ui.removeCallbacks(bootWatch); ui.postDelayed(bootWatch, BOOT_TIMEOUT); }
        if (externalOpen) { externalOpen = false; js("window.__native&&__native('external-closed')"); }
        else if (updatePending && (eng == null || !eng.active())) { updatePending = false; web.reload(); }
        checkUpdate();
    }

    @Override
    protected void onDestroy() {
        releasePlayer();
        if (eng != null) eng.release();
        if (web != null) web.destroy();
        super.onDestroy();
    }
}
