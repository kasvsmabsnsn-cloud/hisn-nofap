package com.my.newproject;

import android.accessibilityservice.AccessibilityService;
import android.graphics.Bitmap;
import android.hardware.HardwareBuffer;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.view.Display;
import android.widget.Toast;

import java.util.concurrent.Executor;

public class VisualGuardEngine {

    public interface VisualCallback {
        void onResult(boolean isNsfw, float aiRisk, Bitmap blurSnapshot);
    }

    private static final boolean DEBUG_TOAST = false; // اجعلها false بعد انتهاء الاختبار

    private static final int MODEL_INPUT_SIZE = 224;
    private static final int BAND_COUNT = 3;

    // نظام التأكيد الثنائي لتقليل الإنذارات الكاذبة:
    // 85%+ -> طرد فوري من أول لقطة
    // 68%..84% -> يحتاج لقطتين متتاليتين للتأكيد
    private static final float INSTANT_THRESHOLD = 0.85f;
    private static final float CONFIRM_THRESHOLD = 0.68f;

    private static final int[] stripHash = new int[BAND_COUNT];
    private static final float[] stripScore = new float[]{-1f, -1f, -1f};
    private static volatile int consecutiveHits = 0;
    private static volatile boolean isScanning = false;

    private static final Handler MAIN_HANDLER = new Handler(Looper.getMainLooper());

    private static final Executor BG_EXECUTOR = new Executor() {
        @Override
        public void execute(Runnable command) {
            new Thread(command).start();
        }
    };

    public static void resetFrameSignature() {
        consecutiveHits = 0;
        for (int i = 0; i < BAND_COUNT; i++) {
            stripHash[i] = 0;
            stripScore[i] = -1f;
        }
    }

    public static void scanScreen(final AccessibilityService service, final VisualCallback callback) {
        if (Build.VERSION.SDK_INT < 30 || service == null || isScanning) {
            return;
        }
        isScanning = true;

        try {
            service.takeScreenshot(
                    Display.DEFAULT_DISPLAY,
                    BG_EXECUTOR,
                    new AccessibilityService.TakeScreenshotCallback() {
                        @Override
                        public void onSuccess(AccessibilityService.ScreenshotResult result) {
                            HardwareBuffer buffer = null;
                            Bitmap hwBitmap = null;
                            Bitmap softBitmap = null;

                            try {
                                buffer = result.getHardwareBuffer();
                                if (buffer == null) return;

                                hwBitmap = Bitmap.wrapHardwareBuffer(buffer, result.getColorSpace());
                                if (hwBitmap == null) return;

                                softBitmap = hwBitmap.copy(Bitmap.Config.ARGB_8888, false);
                                if (softBitmap == null) return;

                                hwBitmap.recycle();
                                hwBitmap = null;

                                int w = softBitmap.getWidth();
                                int h = softBitmap.getHeight();
                                boolean landscape = w > h;

                                float bestRisk = 0f;
                                int[] hashBuf = new int[MODEL_INPUT_SIZE];

                                for (int i = 0; i < BAND_COUNT; i++) {
                                    Bitmap band = null;
                                    try {
                                        int y0 = (int) ((long) h * i / BAND_COUNT);
                                        int y1 = (int) ((long) h * (i + 1) / BAND_COUNT);
                                        int x0 = (int) ((long) w * i / BAND_COUNT);
                                        int x1 = (int) ((long) w * (i + 1) / BAND_COUNT);

                                        band = landscape
                                                ? Downscale.boxRegion(softBitmap, x0, x1, 0, h, MODEL_INPUT_SIZE)
                                                : Downscale.boxRegion(softBitmap, 0, w, y0, y1, MODEL_INPUT_SIZE);

                                        int hVal = inputHash(band, hashBuf);
                                        float score;
                                        if (hVal == stripHash[i] && stripScore[i] >= 0f) {
                                            score = stripScore[i];
                                        } else {
                                            score = NsfwClassifier.score(service, band);
                                            stripScore[i] = score;
                                            stripHash[i] = hVal;
                                        }

                                        if (score > bestRisk) {
                                            bestRisk = score;
                                        }
                                        // توقف مبكر للشرائح عند تجاوز عتبة الطرد الفوري
                                        if (bestRisk >= INSTANT_THRESHOLD) {
                                            break;
                                        }
                                    } finally {
                                        if (band != null && !band.isRecycled()) {
                                            band.recycle();
                                        }
                                    }
                                }

                                final float finalRisk = bestRisk;
                                boolean isNsfw = false;

                                if (finalRisk >= INSTANT_THRESHOLD) {
                                    isNsfw = true;
                                    consecutiveHits = 0;
                                } else if (finalRisk >= CONFIRM_THRESHOLD) {
                                    consecutiveHits++;
                                    if (consecutiveHits >= 2) {
                                        isNsfw = true;
                                        consecutiveHits = 0;
                                    }
                                } else {
                                    consecutiveHits = 0;
                                }

                                final int currentHits = consecutiveHits;
                                if (DEBUG_TOAST) {
                                    MAIN_HANDLER.post(new Runnable() {
                                        @Override
                                        public void run() {
                                            Toast.makeText(
                                                    service.getApplicationContext(),
                                                    "AI Risk: " + Math.round(finalRisk * 100) + "% | Hits: " + currentHits,
                                                    Toast.LENGTH_SHORT
                                            ).show();
                                        }
                                    });
                                }

                                Bitmap blurSnapshot = null;
                                if (isNsfw) {
                                    resetFrameSignature();
                                    blurSnapshot = Bitmap.createScaledBitmap(
                                            softBitmap,
                                            Math.max(1, w / 10),
                                            Math.max(1, h / 10),
                                            true
                                    );
                                }

                                softBitmap.recycle();
                                softBitmap = null;

                                if (callback != null) {
                                    callback.onResult(isNsfw, finalRisk, blurSnapshot);
                                } else if (blurSnapshot != null && !blurSnapshot.isRecycled()) {
                                    blurSnapshot.recycle();
                                }
                            } catch (Exception ignored) {
                            } finally {
                                if (softBitmap != null && !softBitmap.isRecycled()) softBitmap.recycle();
                                if (hwBitmap != null && !hwBitmap.isRecycled()) hwBitmap.recycle();
                                if (buffer != null) buffer.close();
                                isScanning = false;
                            }
                        }

                        @Override
                        public void onFailure(final int errorCode) {
                            isScanning = false;
                        }
                    }
            );
        } catch (Exception ignored) {
            isScanning = false;
        }
    }

    private static int inputHash(Bitmap in, int[] buf) {
        int w = in.getWidth();
        int h = in.getHeight();
        int hash = 17;
        for (int y = 0; y < h; y += 2) {
            in.getPixels(buf, 0, w, 0, y, w, 1);
            for (int x = 0; x < w; x += 2) {
                hash = hash * 31 + buf[x];
            }
        }
        return hash == 0 ? 1 : hash;
    }
}
