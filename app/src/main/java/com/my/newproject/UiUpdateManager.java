package com.my.newproject;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.webkit.WebView;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;

public class UiUpdateManager {

    private static final String UI_CONFIG_URL =
            "https://private-d338e-default-rtdb.firebaseio.com/killer_salafi_guard/ui_config.json";
    private static final String PREF_NAME = "killer_control";
    private static final String KEY_UI_VERSION = "cached_ui_version";
    private static final String CACHE_FILE_NAME = "cached_ui.html";
    private static final String TEMP_FILE_NAME = "cached_ui.tmp";

    // 1. تحميل أسرع نسخة متاحة فوراً (الكاش المحلي وإلا النسخة المدمجة)
    public static void loadBestUi(Context ctx, WebView webView, String fallbackHtml) {
        String htmlToLoad = readCachedHtml(ctx);
        if (htmlToLoad == null || !isValidHtml(htmlToLoad)) {
            htmlToLoad = fallbackHtml;
        }
        webView.loadDataWithBaseURL("file:///android_asset/", htmlToLoad, "text/html", "UTF-8", null);
    }

    // 2. المزامنة الصامتة في الخلفية وتحديث الواجهة تلقائياً لو فيه إصدار جديد
    public static void syncUiInBackground(final Activity activity, final WebView webView) {
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    String configJson = httpGet(UI_CONFIG_URL);
                    if (configJson == null || configJson.isEmpty() || configJson.equals("null")) {
                        return;
                    }

                    JSONObject obj = new JSONObject(configJson);
                    int remoteVersion = obj.optInt("version", 0);
                    String uiUrl = obj.optString("url", "").trim();

                    if (remoteVersion <= 0 || !uiUrl.startsWith("https://")) {
                        return;
                    }

                    SharedPreferences prefs = activity.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
                    int localVersion = prefs.getInt(KEY_UI_VERSION, 0);

                    File cacheFile = new File(activity.getFilesDir(), CACHE_FILE_NAME);
                    if (remoteVersion <= localVersion && cacheFile.exists()) {
                        return; // الواجهة محدّثة بالفعل
                    }

                    // إضافة Cache-Buster عشان نضمن سحب أحدث ملف من Hosting
                    String fetchUrl = uiUrl + (uiUrl.contains("?") ? "&v=" : "?v=") + remoteVersion;
                    final String newHtml = httpGet(fetchUrl);

                    if (!isValidHtml(newHtml)) {
                        return; // رفض الملف لو ناقص أو تالف
                    }

                    // حفظ ذري (Atomic Save): اكتب في ملف مؤقت ثم بدّل القديم
                    if (saveHtmlAtomically(activity, newHtml)) {
                        prefs.edit().putInt(KEY_UI_VERSION, remoteVersion).commit();

                        activity.runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                try {
                                    webView.loadDataWithBaseURL(
                                            "file:///android_asset/",
                                            newHtml,
                                            "text/html",
                                            "UTF-8",
                                            null
                                    );
                                } catch (Exception ignored) {
                                }
                            }
                        });
                    }
                } catch (Exception ignored) {
                }
            }
        }).start();
    }

    private static boolean isValidHtml(String content) {
        if (content == null || content.length() < 200) return false;
        String lower = content.toLowerCase();
        return lower.contains("<html") && lower.contains("</html>");
    }

    private static boolean saveHtmlAtomically(Context ctx, String html) {
        FileOutputStream fos = null;
        try {
            File tempFile = new File(ctx.getFilesDir(), TEMP_FILE_NAME);
            File finalFile = new File(ctx.getFilesDir(), CACHE_FILE_NAME);

            fos = new FileOutputStream(tempFile);
            fos.write(html.getBytes("UTF-8"));
            fos.flush();
            fos.close();
            fos = null;

            if (finalFile.exists()) {
                finalFile.delete();
            }
            return tempFile.renameTo(finalFile);
        } catch (Exception e) {
            return false;
        } finally {
            try {
                if (fos != null) fos.close();
            } catch (Exception ignored) {
            }
        }
    }

    private static String readCachedHtml(Context ctx) {
        FileInputStream fis = null;
        try {
            File file = new File(ctx.getFilesDir(), CACHE_FILE_NAME);
            if (!file.exists()) return null;

            fis = new FileInputStream(file);
            BufferedReader reader = new BufferedReader(new InputStreamReader(fis, "UTF-8"));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) {
                sb.append(line).append("\n");
            }
            reader.close();
            return sb.toString();
        } catch (Exception e) {
            return null;
        } finally {
            try {
                if (fis != null) fis.close();
            } catch (Exception ignored) {
            }
        }
    }

    private static String httpGet(String urlStr) {
        HttpURLConnection conn = null;
        try {
            URL url = new URL(urlStr);
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("GET");
            conn.setUseCaches(false);
            conn.setConnectTimeout(6000);
            conn.setReadTimeout(8000);

            if (conn.getResponseCode() == 200) {
                BufferedReader reader = new BufferedReader(
                        new InputStreamReader(conn.getInputStream(), "UTF-8")
                );
                StringBuilder sb = new StringBuilder();
                String line;
                while ((line = reader.readLine()) != null) {
                    sb.append(line).append("\n");
                }
                reader.close();
                return sb.toString().trim();
            }
        } catch (Exception ignored) {
        } finally {
            if (conn != null) conn.disconnect();
        }
        return null;
    }
}
