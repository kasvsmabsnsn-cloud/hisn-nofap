package com.my.newproject;

import android.content.Context;
import android.graphics.Bitmap;
import android.os.SystemClock;

import org.tensorflow.lite.DataType;
import org.tensorflow.lite.Interpreter;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

public final class NsfwClassifier {

    private static final String MODEL_ASSET = "mahmoud-v2.tflite";
    private static final int DEFAULT_SIZE = 224;
    private static final int CHANNELS = 3;
    private static final int FLOAT_BYTES = 4;
    private static final int THREADS_FAST = 4;
    private static final int THREADS_SAFE = 2;
    private static final int COPY_BUFFER = 8192;
    private static final float MAX_BYTE = 255f;
    private static final long RUN_WAIT_MS = 2000L;
    private static final long RETRY_MS = 5000L;

    private static final class Model {
        Interpreter interp;
        int size = DEFAULT_SIZE;
        int outSize = 1;
        boolean floatIn = false;
        boolean failed = false;
        ByteBuffer keep;
        long retryAt = 0L;
        final ReentrantLock lock = new ReentrantLock();
    }

    private static volatile Model frame = new Model();

    private NsfwClassifier() {
    }

    public static synchronized boolean init(Context c) {
        ensureFrame(c);
        return frame.interp != null;
    }

    public static float threshold() {
        return 0.60f;
    }

    public static float score(Context c, Bitmap b) {
        if (b == null) return 0f;
        ensureFrame(c);
        Model m = frame;
        if (m.interp == null) return 0f;

        boolean locked = false;
        try {
            locked = m.lock.tryLock(RUN_WAIT_MS, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        if (!locked) return 0f;

        try {
            return runLocked(m.interp, m.size, m.outSize, m.floatIn, b);
        } finally {
            m.lock.unlock();
        }
    }

    private static void ensureFrame(Context c) {
        if (c == null || frame.interp != null) return;
        if (frame.failed && SystemClock.elapsedRealtime() < frame.retryAt) return;

        if (!tryLoad(c.getApplicationContext(), frame, MODEL_ASSET)) {
            frame.failed = true;
            frame.interp = null;
            frame.retryAt = SystemClock.elapsedRealtime() + RETRY_MS;
        }
    }

    private static boolean tryLoad(Context c, Model m, String asset) {
        Interpreter it = null;
        try {
            File f = copyModel(c, asset);
            it = openFile(f);
        } catch (Throwable ignored) {
            it = null;
        }

        if (it == null) {
            try {
                byte[] data = readAsset(c, asset);
                ByteBuffer direct = ByteBuffer.allocateDirect(data.length).order(ByteOrder.nativeOrder());
                direct.put(data);
                direct.rewind();
                it = openBuffer(direct);
                m.keep = direct;
            } catch (Throwable ignored) {
                return false;
            }
        }

        try {
            int[] shape = it.getInputTensor(0).shape();
            if (shape != null && shape.length >= 2) {
                int size = (shape.length == 4 && shape[1] == CHANNELS) ? shape[2] : shape[1];
                if (size > 0) m.size = size;
            }
            int[] oshape = it.getOutputTensor(0).shape();
            if (oshape != null && oshape.length >= 2 && oshape[1] > 0) {
                m.outSize = oshape[1];
            }
            m.floatIn = it.getInputTensor(0).dataType() == DataType.FLOAT32;
            if (m.outSize != 1 && m.outSize != 2 && m.outSize != 3 && m.outSize != 5) {
                return false;
            }
        } catch (Throwable ignored) {
            return false;
        }

        m.interp = it;
        m.failed = false;
        return true;
    }

private static Interpreter openFile(File f) {
    try {
        Interpreter.Options o = new Interpreter.Options();
        o.setNumThreads(THREADS_FAST);
        o.setUseXNNPACK(true);
        return new Interpreter(f, o);
    } catch (Throwable ignored) {
        try {
            Interpreter.Options o = new Interpreter.Options();
            o.setNumThreads(THREADS_SAFE);
            return new Interpreter(f, o);
        } catch (Throwable t) {
            throw new RuntimeException("TFLite Error: " + t.getMessage(), t);
        }
    }
}



    
    private static Interpreter openBuffer(ByteBuffer b) {
        try {
            Interpreter.Options o = new Interpreter.Options();
            o.setNumThreads(THREADS_FAST);
            o.setUseXNNPACK(true);
            return new Interpreter(b, o);
        } catch (Throwable t) {
            Interpreter.Options o = new Interpreter.Options();
            o.setNumThreads(THREADS_SAFE);
            return new Interpreter(b, o);
        }
    }

    private static byte[] readAsset(Context c, String asset) throws Exception {
        InputStream in = c.getAssets().open(asset);
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream(1 << 20);
            byte[] buf = new byte[COPY_BUFFER];
            int read;
            while ((read = in.read(buf)) > 0) bos.write(buf, 0, read);
            return bos.toByteArray();
        } finally {
            try { in.close(); } catch (Throwable ignored) {}
        }
    }

    private static File copyModel(Context c, String asset) throws Exception {
        File target = new File(c.getCacheDir(), asset + ".bin");
        File tmp = new File(c.getCacheDir(), asset + ".tmp");
        try (InputStream in = c.getAssets().open(asset);
             OutputStream out = new FileOutputStream(tmp)) {
            byte[] buffer = new byte[COPY_BUFFER];
            int read;
            while ((read = in.read(buffer)) > 0) out.write(buffer, 0, read);
            out.flush();
        }
        if (target.exists()) target.delete();
        if (!tmp.renameTo(target)) throw new IllegalStateException("rename failed");
        return target;
    }

    private static float runLocked(Interpreter interp, int size, int outSize, boolean floatIn, Bitmap b) {
        Bitmap scaled = null;
        try {
            Bitmap in = b;
            if (b.getWidth() != size || b.getHeight() != size) {
                scaled = Bitmap.createScaledBitmap(b, size, size, true);
                in = scaled;
            }
            int pixelCount = size * size;
            int[] px = new int[pixelCount];
            in.getPixels(px, 0, size, 0, 0, size, size);

            ByteBuffer buf;
            if (floatIn) {
                boolean raw = (outSize == 3);
                buf = ByteBuffer.allocateDirect(pixelCount * CHANNELS * FLOAT_BYTES)
                        .order(ByteOrder.nativeOrder());
                for (int p : px) {
                    if (raw) {
                        buf.putFloat((p >> 16) & 0xFF);
                        buf.putFloat((p >> 8) & 0xFF);
                        buf.putFloat(p & 0xFF);
                    } else {
                        buf.putFloat(((p >> 16) & 0xFF) / MAX_BYTE);
                        buf.putFloat(((p >> 8) & 0xFF) / MAX_BYTE);
                        buf.putFloat((p & 0xFF) / MAX_BYTE);
                    }
                }
            } else {
                buf = ByteBuffer.allocateDirect(pixelCount * CHANNELS)
                        .order(ByteOrder.nativeOrder());
                for (int p : px) {
                    buf.put((byte) ((p >> 16) & 0xFF));
                    buf.put((byte) ((p >> 8) & 0xFF));
                    buf.put((byte) (p & 0xFF));
                }
            }
            buf.rewind();

            if (outSize == 2) {
                float[][] o2 = new float[1][2];
                interp.run(buf, o2);
                return clamp(o2[0][1]);
            }
            if (outSize == 3) {
                float[][] o3 = new float[1][3];
                interp.run(buf, o3);
                return clamp(o3[0][0] + o3[0][1]);
            }
            if (outSize == 5) {
                float[][] o5 = new float[1][5];
                interp.run(buf, o5);
                return clamp(o5[0][3] + o5[0][1] + o5[0][4]);
            }
            float[][] out = new float[1][1];
            interp.run(buf, out);
            return clamp(out[0][0]);
        } catch (Throwable t) {
            return 0f;
        } finally {
            if (scaled != null && !scaled.isRecycled()) scaled.recycle();
        }
    }

    private static float clamp(float v) {
        return v < 0f ? 0f : (v > 1f ? 1f : v);
    }
}
