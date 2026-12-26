package com.my.newproject;

import android.content.Context;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

public final class TextContextJudge {

    private static final String ASSET_NAME = "text_model.json";
    private static final String LIVE_FILE_NAME = "text_model_live.json";

    private static final Pattern DIACRITICS = Pattern.compile("[\u064B-\u065F\u0670\u0640]");
    private static final Pattern ALEF = Pattern.compile("[أإآٱ]");
    private static final Pattern REPEAT = Pattern.compile("(.)\\1{2,}");
    private static final Pattern OBF_SEP = Pattern.compile("([\u0621-\u064Aa-z])[%#$@*._\\-!]+(?=[\u0621-\u064Aa-z])");
    private static final Pattern NON_WORD = Pattern.compile("[^\\p{L}\\p{N}_\\s]");
    private static final Pattern MULTI_SPACE = Pattern.compile("\\s+");

    private static final class ModelData {
        final int version;
        final double bias;
        final double threshold;
        final boolean useL2;
        final double wordBoost;
        final Map<String, Double> idf;
        final Map<String, Double> weights;

        ModelData(int version, double bias, double threshold, boolean useL2, double wordBoost,
                  Map<String, Double> idf, Map<String, Double> weights) {
            this.version = version;
            this.bias = bias;
            this.threshold = threshold;
            this.useL2 = useL2;
            this.wordBoost = wordBoost;
            this.idf = idf;
            this.weights = weights;
        }
    }

    private static volatile ModelData activeModel = null;
    private static volatile boolean syncing = false;

    private TextContextJudge() {}

    /** تحميل النموذج محلياً (الملف المحدّث أولاً، وإلا نسخة assets). */
    public static synchronized void ensureLoaded(Context context) {
        if (activeModel != null || context == null) return;
        Context app = context.getApplicationContext();

        // 1. محاولة تحميل النسخة المحدّثة من Firebase المحفوظة محلياً
        File liveFile = new File(app.getFilesDir(), LIVE_FILE_NAME);
        if (liveFile.exists() && liveFile.length() > 100) {
            try {
                String json = readStream(new FileInputStream(liveFile));
                ModelData parsed = parseModel(json);
                if (parsed != null) {
                    activeModel = parsed;
                    return;
                }
            } catch (Throwable ignored) {}
        }

        // 2. الرجوع للنسخة الأساسية المدمجة في assets
        try {
            String json = readStream(app.getAssets().open(ASSET_NAME));
            ModelData parsed = parseModel(json);
            if (parsed != null) {
                activeModel = parsed;
            }
        } catch (Throwable ignored) {}
    }

    /** سحب أحدث نموذج من رابط Firebase Storage في الخلفية وتحديثه حياً في الرام. */
    public static void syncFromFirebase(final Context context, final String firebaseDownloadUrl) {
        if (context == null || firebaseDownloadUrl == null || firebaseDownloadUrl.isEmpty() || syncing) {
            return;
        }
        syncing = true;
        final Context app = context.getApplicationContext();

        new Thread(new Runnable() {
            @Override
            public void run() {
                HttpURLConnection conn = null;
                try {
                    URL url = new URL(firebaseDownloadUrl);
                    conn = (HttpURLConnection) url.openConnection();
                    conn.setConnectTimeout(8000);
                    conn.setReadTimeout(12000);
                    conn.setRequestMethod("GET");

                    if (conn.getResponseCode() == 200) {
                        String json = readStream(conn.getInputStream());
                        ModelData remote = parseModel(json);
                        if (remote != null) {
                            ModelData current = activeModel;
                            if (current == null || remote.version >= current.version) {
                                // حفظ ذري (Atomic Save) لتجنب تلف الملف لو انقطعت الكهرباء أو أُغلق التطبيق
                                File tmp = new File(app.getFilesDir(), LIVE_FILE_NAME + ".tmp");
                                File target = new File(app.getFilesDir(), LIVE_FILE_NAME);
                                FileOutputStream fos = new FileOutputStream(tmp);
                                try {
                                    fos.write(json.getBytes("UTF-8"));
                                    fos.flush();
                                } finally {
                                    fos.close();
                                }
                                if (tmp.renameTo(target)) {
                                    activeModel = remote; // Hot-Swap فوري في الرام
                                }
                            }
                        }
                    }
                } catch (Throwable ignored) {
                } finally {
                    if (conn != null) conn.disconnect();
                    syncing = false;
                }
            }
        }).start();
    }

    /**
     * حساب احتمالية الخطورة (من 0.0 إلى 1.0).
     * Fail-Safe: لو النموذج مش محمّل لأي سبب يرجّع 1.0 عشان ما يفتحش ثغرة مرور.
     */
    public static double predictRisk(Context context, String rawText) {
        if (activeModel == null && context != null) {
            ensureLoaded(context);
        }
        ModelData m = activeModel;
        if (m == null) return 1.0;

        List<String> feats = extractFeatures(rawText);
        if (feats.isEmpty()) return 0.0;

        Map<String, Integer> counts = new HashMap<String, Integer>();
        for (String f : feats) {
            Integer c = counts.get(f);
            counts.put(f, c == null ? 1 : c + 1);
        }

        if (m.useL2) {
            Map<String, Double> vec = new HashMap<String, Double>();
            double sq = 0.0;
            for (Map.Entry<String, Integer> e : counts.entrySet()) {
                String k = e.getKey();
                if (m.weights.containsKey(k)) {
                    Double idfVal = m.idf.get(k);
                    double idf = idfVal != null ? idfVal : 1.0;
                    double boost = k.startsWith("w|") ? m.wordBoost : 1.0;
                    double v = (1.0 + Math.log(e.getValue())) * idf * boost;
                    vec.put(k, v);
                    sq += v * v;
                }
            }
            if (sq <= 0.0) return 0.0;
            double inv = 1.0 / Math.sqrt(sq);
            double z = m.bias;
            for (Map.Entry<String, Double> e : vec.entrySet()) {
                Double w = m.weights.get(e.getKey());
                if (w != null) z += (e.getValue() * inv) * w;
            }
            return sigmoid(z);
        }

        double total = (double) feats.size();
        double z = m.bias;
        for (Map.Entry<String, Integer> e : counts.entrySet()) {
            Double w = m.weights.get(e.getKey());
            if (w != null) {
                Double idfVal = m.idf.get(e.getKey());
                double idf = idfVal != null ? idfVal : 1.0;
                z += (e.getValue() / total) * idf * w;
            }
        }
        return sigmoid(z);
    }

    public static double getThreshold() {
        ModelData m = activeModel;
        return m != null ? m.threshold : 0.55;
    }

    private static String normalizeText(String text) {
        if (text == null || text.isEmpty()) return "";
        String s = Normalizer.normalize(text.toLowerCase(Locale.ROOT), Normalizer.Form.NFKC);
        s = DIACRITICS.matcher(s).replaceAll("");
        s = ALEF.matcher(s).replaceAll("ا");
        s = s.replace('ة', 'ه').replace('ى', 'ي');
        s = s.replace('0', 'o').replace('1', 'i').replace('@', 'a');
        s = REPEAT.matcher(s).replaceAll("$1$1");
        s = OBF_SEP.matcher(s).replaceAll("$1");
        s = NON_WORD.matcher(s).replaceAll(" ");
        return MULTI_SPACE.matcher(s).replaceAll(" ").trim();
    }

    private static List<String> extractFeatures(String text) {
        String norm = normalizeText(text);
        List<String> feats = new ArrayList<String>();
        if (norm.isEmpty()) return feats;

        String[] words = norm.split(" ");
        for (int i = 0; i < words.length; i++) {
            String w = words[i];
            if (w.isEmpty()) continue;
            feats.add("w|" + w);
            if (i > 0 && !words[i - 1].isEmpty()) {
                feats.add("w|" + words[i - 1] + " " + w);
            }
        }

        String padded = " " + norm + " ";
        int len = padded.length();
        for (int n = 3; n <= 5; n++) {
            for (int i = 0; i <= len - n; i++) {
                feats.add("c|" + padded.substring(i, i + n));
            }
        }
        return feats;
    }

    private static double sigmoid(double z) {
        if (z >= 0.0) {
            return 1.0 / (1.0 + Math.exp(-Math.min(z, 35.0)));
        }
        double ez = Math.exp(Math.max(z, -35.0));
        return ez / (1.0 + ez);
    }

    private static ModelData parseModel(String jsonStr) {
        try {
            JSONObject obj = new JSONObject(jsonStr);
            int version = obj.optInt("version", 1);
            double bias = obj.getDouble("bias");
            double threshold = obj.optDouble("threshold", 0.55);
            boolean useL2 = "l2".equals(obj.optString("norm", ""));
            double wordBoost = obj.optDouble("word_boost", 1.5);

            JSONObject idfObj = obj.getJSONObject("idf");
            JSONObject wObj = obj.getJSONObject("weights");

            Map<String, Double> idf = new HashMap<String, Double>();
            Iterator<String> it1 = idfObj.keys();
            while (it1.hasNext()) {
                String k = it1.next();
                idf.put(k, idfObj.getDouble(k));
            }

            Map<String, Double> weights = new HashMap<String, Double>();
            Iterator<String> it2 = wObj.keys();
            while (it2.hasNext()) {
                String k = it2.next();
                weights.put(k, wObj.getDouble(k));
            }

            if (weights.isEmpty()) return null;
            return new ModelData(version, bias, threshold, useL2, wordBoost, idf, weights);
        } catch (Throwable t) {
            return null;
        }
    }

    private static String readStream(InputStream in) throws Exception {
        BufferedReader br = new BufferedReader(new InputStreamReader(in, "UTF-8"));
        StringBuilder sb = new StringBuilder();
        try {
            String line;
            while ((line = br.readLine()) != null) {
                sb.append(line);
            }
        } finally {
            br.close();
        }
        return sb.toString();
    }
}
