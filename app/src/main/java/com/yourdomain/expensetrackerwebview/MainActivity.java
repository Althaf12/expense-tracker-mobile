package com.yourdomain.expensetrackerwebview;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.DownloadManager;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.util.Base64;
import android.webkit.CookieManager;
import android.webkit.DownloadListener;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import android.content.pm.PackageManager;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;

public class MainActivity extends AppCompatActivity {
    private WebView webView;
    private ValueCallback<Uri[]> filePathCallback;
    private static final int STORAGE_PERMISSION_CODE = 101;

    private final ActivityResultLauncher<Intent> fileChooserLauncher =
        registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
            if (filePathCallback == null) return;
            Uri[] results = null;
            if (result.getResultCode() == Activity.RESULT_OK && result.getData() != null) {
                Uri dataUri = result.getData().getData();
                if (dataUri != null) {
                    results = new Uri[]{dataUri};
                }
            }
            filePathCallback.onReceiveValue(results);
            filePathCallback = null;
        });

    // JavaScript interface to receive blob data and save it
    private class BlobDownloadInterface {
        @JavascriptInterface
        public void receiveBase64(String base64Data, String fileName) {
            try {
                String data = base64Data.contains(",") ? base64Data.split(",")[1] : base64Data;
                byte[] bytes = Base64.decode(data, Base64.DEFAULT);

                File downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
                if (!downloadsDir.exists()) downloadsDir.mkdirs();

                // Ensure unique filename
                String safeName = (fileName == null || fileName.isEmpty()) ? "download" : fileName;
                File file = new File(downloadsDir, safeName);
                int count = 1;
                while (file.exists()) {
                    int dot = safeName.lastIndexOf('.');
                    String base = dot > 0 ? safeName.substring(0, dot) : safeName;
                    String ext  = dot > 0 ? safeName.substring(dot) : "";
                    file = new File(downloadsDir, base + "(" + count++ + ")" + ext);
                }

                FileOutputStream fos = new FileOutputStream(file);
                fos.write(bytes);
                fos.close();

                final String path = file.getAbsolutePath();
                runOnUiThread(() -> showLongToast("Downloaded: " + path));
            } catch (IOException e) {
                runOnUiThread(() -> Toast.makeText(MainActivity.this,
                    "Download failed: " + e.getMessage(), Toast.LENGTH_LONG).show());
            }
        }
    }

    /** Shows a toast that stays visible for ~10 seconds by re-posting itself. */
    private void showLongToast(String message) {
        Toast toast = Toast.makeText(this, message, Toast.LENGTH_LONG);
        toast.show();
        android.os.Handler h = new android.os.Handler(android.os.Looper.getMainLooper());
        h.postDelayed(toast::show, 3500);
        h.postDelayed(toast::show, 7000);
    }

    /** JS injected into every page to intercept blob: download link clicks. */
    private static final String BLOB_INTERCEPT_JS =
        "(function() {" +
        "  if (window._blobInterceptInstalled) return;" +
        "  window._blobInterceptInstalled = true;" +
        "  document.addEventListener('click', function(e) {" +
        "    var a = e.target.closest ? e.target.closest('a') : null;" +
        "    if (!a) { var t = e.target; while(t){ if(t.tagName==='A'){a=t;break;} t=t.parentElement;} }" +
        "    if (!a || !a.href || !a.href.startsWith('blob:')) return;" +
        "    e.preventDefault();" +
        "    var href = a.href;" +
        "    var name = a.download || href.split('/').pop() || 'download';" +
        "    var xhr = new XMLHttpRequest();" +
        "    xhr.open('GET', href, true);" +
        "    xhr.responseType = 'blob';" +
        "    xhr.onload = function() {" +
        "      var reader = new FileReader();" +
        "      reader.onloadend = function() {" +
        "        _blobReceiver.receiveBase64(reader.result, name);" +
        "      };" +
        "      reader.readAsDataURL(xhr.response);" +
        "    };" +
        "    xhr.onerror = function() {" +
        "      _blobReceiver.receiveBase64('ERROR', name);" +
        "    };" +
        "    xhr.send();" +
        "  }, true);" +
        "})();";

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        webView = new WebView(this);
        setContentView(webView);

        // Request WRITE_EXTERNAL_STORAGE for Android < 10
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            if (ContextCompat.checkSelfPermission(this, android.Manifest.permission.WRITE_EXTERNAL_STORAGE)
                    != PackageManager.PERMISSION_GRANTED) {
                ActivityCompat.requestPermissions(this,
                    new String[]{android.Manifest.permission.WRITE_EXTERNAL_STORAGE},
                    STORAGE_PERMISSION_CODE);
            }
        }

        WebSettings webSettings = webView.getSettings();
        webSettings.setJavaScriptEnabled(true);
        webSettings.setDomStorageEnabled(true);
        webSettings.setDatabaseEnabled(true);
        webSettings.setAllowFileAccess(true);
        webSettings.setAllowContentAccess(true);
        webSettings.setLoadWithOverviewMode(true);
        webSettings.setUseWideViewPort(true);
        webSettings.setJavaScriptCanOpenWindowsAutomatically(true);
        webSettings.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);

        String userAgent = webSettings.getUserAgentString().replace("; wv", "");
        webSettings.setUserAgentString(userAgent);

        CookieManager cookieManager = CookieManager.getInstance();
        cookieManager.setAcceptCookie(true);
        cookieManager.setAcceptThirdPartyCookies(webView, true);

        // Register the blob receiver interface once (stays for the lifetime of the WebView)
        webView.addJavascriptInterface(new BlobDownloadInterface(), "_blobReceiver");

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                CookieManager.getInstance().flush();
                // Inject blob-intercept script into every page
                view.evaluateJavascript(BLOB_INTERCEPT_JS, null);
            }
        });

        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView webView, ValueCallback<Uri[]> filePathCallback,
                                             FileChooserParams fileChooserParams) {
                if (MainActivity.this.filePathCallback != null) {
                    MainActivity.this.filePathCallback.onReceiveValue(null);
                }
                MainActivity.this.filePathCallback = filePathCallback;
                Intent intent = fileChooserParams.createIntent();
                intent.setType("*/*");
                try {
                    fileChooserLauncher.launch(intent);
                } catch (Exception e) {
                    MainActivity.this.filePathCallback = null;
                    Toast.makeText(MainActivity.this, "Cannot open file chooser", Toast.LENGTH_SHORT).show();
                    return false;
                }
                return true;
            }
        });

        webView.setDownloadListener((url, userAgent2, contentDisposition, mimetype, contentLength) -> {
            if (url.startsWith("blob:")) {
                // Fallback: trigger via JS if the click-intercept missed it
                String fileName = getFileNameFromUrl(url, contentDisposition);
                String js = "(function(){" +
                    "var xhr=new XMLHttpRequest();" +
                    "xhr.open('GET','" + url + "',true);" +
                    "xhr.responseType='blob';" +
                    "xhr.onload=function(){" +
                    "  var r=new FileReader();" +
                    "  r.onloadend=function(){_blobReceiver.receiveBase64(r.result,'" + fileName + "');};" +
                    "  r.readAsDataURL(xhr.response);" +
                    "};" +
                    "xhr.send();" +
                    "})();";
                webView.evaluateJavascript(js, null);
                return;
            }

            try {
                DownloadManager.Request request = new DownloadManager.Request(Uri.parse(url));
                request.setMimeType(mimetype);
                String cookies = CookieManager.getInstance().getCookie(url);
                if (cookies != null) request.addRequestHeader("cookie", cookies);
                request.addRequestHeader("User-Agent", userAgent2);
                request.setDescription("Downloading file...");
                String fileName = getFileNameFromUrl(url, contentDisposition);
                request.setTitle(fileName);
                request.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
                request.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName);
                DownloadManager dm = (DownloadManager) getSystemService(Context.DOWNLOAD_SERVICE);
                if (dm != null) {
                    dm.enqueue(request);
                    String destPath = Environment.getExternalStoragePublicDirectory(
                        Environment.DIRECTORY_DOWNLOADS) + "/" + fileName;
                    showLongToast("Downloading to:\n" + destPath);
                }
            } catch (Exception e) {
                Toast.makeText(this, "Download failed: " + e.getMessage(), Toast.LENGTH_LONG).show();
            }
        });

        webView.loadUrl("https://expensetracker.eternivity.com/");
    }

    private String getFileNameFromUrl(String url, String contentDisposition) {
        if (contentDisposition != null && contentDisposition.contains("filename=")) {
            String[] parts = contentDisposition.split("filename=");
            if (parts.length > 1) {
                return parts[1].replace("\"", "").trim();
            }
        }
        String fileName = Uri.parse(url).getLastPathSegment();
        return (fileName != null && !fileName.isEmpty()) ? fileName : "download";
    }

    @Override
    public void onBackPressed() {
        if (webView.canGoBack()) {
            webView.goBack();
        } else {
            super.onBackPressed();
        }
    }
}
