package cz.kdytobylo;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.WindowManager;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;

/**
 * Aplikace = prohlížeč (WebView) + malý server v telefonu.
 * Server vydává stejné stránky jako online/server.js, takže se k němu hráči připojí přes QR kód ve Wi-Fi.
 */
public class MainActivity extends Activity {
    private static GameServer server;
    private static String startError;
    private WebView web;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        // Displej nezhasne, dokud je aplikace otevřená – hostitel čte otázky a server musí běžet.
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        ensureServer();

        web = new WebView(this);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                Uri u = r.getUrl();
                String host = u.getHost();
                if ("localhost".equals(host) || "127.0.0.1".equals(host)) return false;
                try { startActivity(new Intent(Intent.ACTION_VIEW, u)); } catch (Exception ignored) { }
                return true;
            }
        });
        setContentView(web);

        if (saved != null && web.restoreState(saved) != null) return;
        if (server != null) web.loadUrl("http://localhost:" + server.port() + "/hra");
        else web.loadDataWithBaseURL(null,
            "<body style='background:#10243e;color:#fff;font:18px sans-serif;padding:24px'>"
                + "<h2>Server se nepodařilo spustit</h2><p>" + (startError == null ? "" : startError.replace("<", "&lt;")) + "</p>"
                + "<p>Zkus aplikaci zavřít a znovu otevřít.</p></body>",
            "text/html", "utf-8", null);
    }

    private void ensureServer() {
        if (server != null) return;
        Thread t = new Thread(() -> {
            try {
                GameServer g = new GameServer(this::readAsset);
                g.start();
                server = g;
            } catch (Exception e) {
                startError = e.toString();
            }
        }, "kdy-to-bylo-start");
        t.start();
        try { t.join(5000); } catch (InterruptedException ignored) { }
    }

    private byte[] readAsset(String name) throws IOException {
        try (InputStream in = getApplicationContext().getAssets().open("www/" + name)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return out.toByteArray();
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        if (web != null) web.saveState(out);
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        if (web != null && web.canGoBack()) web.goBack();
        else super.onBackPressed();
    }
}
