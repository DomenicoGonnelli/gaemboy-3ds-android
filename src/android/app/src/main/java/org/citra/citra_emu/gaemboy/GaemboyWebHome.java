/*
 * GAEMBOY Android UX34: render the real GAEMBOY 3DS Web Home inside WebView.
 * CSS + Home JavaScript come from the supplied gaemboy-3ds-web repository.
 * The library and emulator remain Android-native. SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.citra.citra_emu.gaemboy;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Collections;
import java.util.Map;
import java.util.HashMap;
import java.util.concurrent.ConcurrentHashMap;

/** A local, same-origin WebView. No remote page can navigate into the Java bridge. */
final class GaemboyWebHome {
    private static final String TAG = "GaemboyWebHome";
    private static final String HOST = "appassets.androidplatform.net";
    private static final String UI_PREFIX = "/gaemboy3ds/";
    private static final String IMAGE_PREFIX = "/gaemboy3ds-native/";
    private static final String HOME = "https://" + HOST + UI_PREFIX + "index.html";
    private final Activity activity;
    private final Actions actions;
    private final WebView view;
    private final Map<String, File> images = new ConcurrentHashMap<>();
    private JSONObject lastLibrary;
    private boolean ready;
    private boolean closed;

    interface Actions {
        void handle(String operation, String gameUri, String value);
    }

    GaemboyWebHome(Activity activity, Actions actions) {
        this.activity = activity;
        this.actions = actions;
        view = new WebView(activity);
        view.setBackgroundColor(Color.rgb(35,0,32));
        view.setOverScrollMode(View.OVER_SCROLL_NEVER);
        WebSettings settings = view.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setJavaScriptCanOpenWindowsAutomatically(false);
        settings.setSupportMultipleWindows(false);
        settings.setSupportZoom(false);
        settings.setBuiltInZoomControls(false);
        settings.setDisplayZoomControls(false);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP)
            settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
            settings.setSafeBrowsingEnabled(true);
        // Bridge receives only simple operation names and IDs already in native library.
        view.addJavascriptInterface(new NativeCommands(), "GaemboyAndroid");
        view.setWebViewClient(new WebViewClient() {
            @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest request) {
                Uri uri=request.getUrl();
                if (!"https".equals(uri.getScheme()) || !HOST.equals(uri.getHost())) return null;
                String path=uri.getPath();
                if (path == null) return missing();
                if (path.startsWith(IMAGE_PREFIX)) {
                    File image=images.get(path);
                    if (image == null || !image.isFile()) return missing();
                    try {
                        // Asynchronous WebView resource thread: do not decode state
                        // previews on the Android UI thread or alter the saved JPEG.
                        File served = path.startsWith(IMAGE_PREFIX + "preview/")
                                ? GaemboyStatePreview.horizontalPreview(image) : image;
                        return response(mime(path), new FileInputStream(served));
                    } catch (IOException error) {return missing();}
                }
                if (!path.startsWith(UI_PREFIX)) return missing();
                String relative=path.substring(UI_PREFIX.length());
                if (!relative.matches("[A-Za-z0-9._/-]+") || relative.contains("..") ||
                        relative.startsWith("/") || relative.isEmpty()) return missing();
                try {
                    InputStream input=activity.getAssets().open("gaemboy3ds_home/"+relative);
                    return response(mime(relative),input);
                } catch (IOException error) {return missing();}
            }
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest request) {
                Uri url=request.getUrl();
                if ("https".equals(url.getScheme()) && HOST.equals(url.getHost()) &&
                        url.getPath()!=null && url.getPath().startsWith(UI_PREFIX)) return false;
                if (request.isForMainFrame() && ("https".equals(url.getScheme()) ||
                        "http".equals(url.getScheme()))) {
                    try {activity.startActivity(new Intent(Intent.ACTION_VIEW,url));}
                    catch(Exception error) {Log.w(TAG,"External browser unavailable");}
                }
                return true; // Never load external content into a bridge-enabled WebView.
            }
            @Override public void onPageFinished(WebView v,String url) {
                if (closed || !HOME.equals(url)) return;
                ready=true;
                deliver();
            }
        });
        view.loadUrl(HOME);
    }

    WebView view() { return view; }
    void pause() {if(!closed)view.onPause();}
    void resume() {if(!closed)view.onResume();}

    void update(JSONObject library, Map<String,File> nativeImages) {
        if (closed) return;
        lastLibrary=library;
        images.clear();
        // Only app-owned files are exposed on virtual paths; arbitrary content://
        // URIs and ROM bytes never appear as WebView resources.
        for (Map.Entry<String, File> entry:nativeImages.entrySet()) {
            String key=entry.getKey(); File value=entry.getValue();
            if (key.startsWith(IMAGE_PREFIX) && value!=null && value.isFile() && owned(value))
                images.put(key,value);
        }
        deliver();
    }

    static String url(String resource, long stamp) {
        return "https://"+HOST+resource+"?v="+stamp;
    }

    private boolean owned(File file) {
        try {
            String path=file.getCanonicalPath();
            String cache=activity.getCacheDir().getCanonicalPath()+File.separator;
            String privateFiles=activity.getFilesDir().getCanonicalPath()+File.separator;
            return path.startsWith(cache) || path.startsWith(privateFiles);
        } catch (IOException error) {return false;}
    }

    private void deliver() {
        if (closed || !ready || lastLibrary == null) return;
        // JSONObject escapes user-defined titles, filenames, and content URIs.
        view.evaluateJavascript("window.GaemboyAndroidHost && window.GaemboyAndroidHost.setLibrary("+
                lastLibrary.toString()+");",null);
    }

    void onBack(Runnable otherwise) {
        if (closed || !ready) {otherwise.run();return;}
        view.evaluateJavascript("window.GaemboyAndroidHost && window.GaemboyAndroidHost.back()", result -> {
            if (!"true".equals(result)) otherwise.run();
        });
    }

    void close() {
        closed=true;
        ready=false;
        lastLibrary=null;
        images.clear();
        view.removeJavascriptInterface("GaemboyAndroid");
        view.stopLoading();
        ViewParent parent=view.getParent();
        if(parent instanceof ViewGroup)((ViewGroup)parent).removeView(view);
        view.destroy();
    }

    private static String mime(String filename) {
        if(filename.endsWith(".html"))return "text/html";
        if(filename.endsWith(".css"))return "text/css";
        if(filename.endsWith(".js"))return "application/javascript";
        if(filename.endsWith(".json"))return "application/json";
        if(filename.endsWith(".png"))return "image/png";
        if(filename.endsWith(".jpg") || filename.endsWith(".jpeg"))return "image/jpeg";
        if(filename.endsWith(".webp"))return "image/webp";
        if(filename.endsWith(".svg"))return "image/svg+xml";
        return "application/octet-stream";
    }
    private static WebResourceResponse response(String mime, InputStream stream) {
        WebResourceResponse result=new WebResourceResponse(mime, "UTF-8", stream);
        result.setResponseHeaders(Collections.singletonMap("Cache-Control","no-store"));
        return result;
    }
    private static WebResourceResponse missing() {
        WebResourceResponse result=response("text/plain",new ByteArrayInputStream(new byte[0]));
        result.setStatusCodeAndReasonPhrase(404,"Not Found");
        return result;
    }

    private final class NativeCommands {
        @JavascriptInterface public void action(String operation,String gameUri,String value) {
            if (closed || operation==null || operation.length()>36 ||
                    gameUri==null || gameUri.length()>8192 || value==null || value.length()>500) return;
            activity.runOnUiThread(()->{
                if (!closed && !activity.isFinishing() && !activity.isDestroyed())
                    actions.handle(operation,gameUri,value);
            });
        }
    }
}
